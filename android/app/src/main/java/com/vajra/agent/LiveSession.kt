package com.vajra.agent

import android.annotation.SuppressLint
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.Uri
import android.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

/**
 * Vajra Live: Skydive's design on the phone. One Gemini Live session over one WebSocket that stays open:
 * your voice streams to the model as you speak (no recording, no separate speech-to-text), the screen
 * streams as pictures with numbered elements when it changes, the model talks back, and it acts through
 * Vajra's own checked tools (tap, type, scroll, open...). You can talk over it to interrupt.
 * Uses the person's own Gemini key; voice and screen go only to Google while Live is on.
 */
class LiveSession(private val service: VajraService, private val onFail: (String) -> Unit) {
    private val prefs = Prefs(service)
    @Volatile var running = false
        private set
    @Volatile private var ready = false
    private var ws: Ws? = null
    @Volatile private var handle: String? = null
    private var modelIdx = 0
    private var reconnects = 0
    private val tools = Executors.newSingleThreadExecutor()
    private val agent = AgentLoop(service, prefs, { !running }, LogBus::log)
    private val screen = Any()
    @Volatile private var labels: Map<Int, String> = emptyMap()
    @Volatile private var lastSig = ""
    private val speech = LinkedBlockingQueue<ByteArray>()
    @Volatile private var lastSpokeAt = 0L
    private var track: AudioTrack? = null
    private val audio = service.getSystemService(AudioManager::class.java)
    private var oldMode = AudioManager.MODE_NORMAL
    private var echoCancel = false
    private val heard = StringBuilder()
    private val said = StringBuilder()
    @Volatile private var turnStart = 0L
    // Timing of one turn, for the debug log: when your words last arrived (about when you stopped),
    // when the model's first action and first spoken audio came.
    @Volatile private var lastHeardAt = 0L
    @Volatile private var firstToolAt = 0L
    @Volatile private var firstAudioAt = 0L
    @Volatile private var toolsThisTurn = 0
    @Volatile private var nudged = false

    fun start() {
        if (running) return
        running = true
        Thread { connect() }.apply { name = "live-connect" }.start()
    }

    fun stop() {
        if (!running) return
        running = false; ready = false
        ws?.close()
        speech.clear()
        runCatching { track?.stop(); track?.release() }
        track = null
        restoreAudio()
        LogBus.log("Vajra Live off.")
    }

    private fun model() = LiveText.MODELS[modelIdx.coerceAtMost(LiveText.MODELS.size - 1)]

    private fun connect() {
        try {
            val w = Ws(LiveText.URL + "?key=" + prefs.keyFor(Providers.GEMINI), ::onMessage, ::onClosed)
            ws = w
            w.connect()
            w.send(LiveText.setup(model(), handle))
        } catch (e: Exception) {
            fail("couldn't connect (${e.message?.take(80)})")
        }
    }

    private fun fail(why: String) {
        LogBus.log("Vajra Live: $why")
        if (!running) return
        stop()
        onFail(why)
    }

    private fun onClosed(code: Int, reason: String) {
        if (!running) return
        ready = false
        LogBus.log("Vajra Live: connection closed ($code ${reason.take(100)})")
        // A model this key can't use: try the next one before the session ever started.
        if (handle == null && modelIdx < LiveText.MODELS.size - 1 && Regex("model|not found|not supported|1008|1007", RegexOption.IGNORE_CASE).containsMatchIn("$code $reason")) {
            modelIdx++; LogBus.log("Vajra Live: trying ${model()}"); Thread { connect() }.start(); return
        }
        if (reconnects++ < 3) { Thread { Thread.sleep(500); if (running) connect() }.start(); return }
        fail("the live connection keeps closing ($reason)")
    }

    private fun onMessage(json: String) {
        for (e in LiveText.read(json)) when (e) {
            LiveText.Event.Ready -> if (!ready) {
                ready = true; reconnects = 0
                LogBus.log("Vajra Live on (${model()}): talk naturally; you can interrupt.")
                if (track == null) { routeAudio(); startSpeaker(); startMic(); startEyes() }
            }
            is LiveText.Event.Speech -> {
                lastSpokeAt = System.currentTimeMillis()
                if (firstAudioAt == 0L) firstAudioAt = lastSpokeAt
                speech.put(Base64.decode(e.pcm24kB64, Base64.DEFAULT))
            }
            is LiveText.Event.Heard -> {
                if (heard.isEmpty()) turnStart = System.currentTimeMillis()
                lastHeardAt = System.currentTimeMillis()
                heard.append(e.text)
                // A question is waiting ("Send it?", "Allow?"): your spoken yes/no answers it.
                if (service.answerByVoice(heard.toString())) LogBus.log("Live: you answered \"${heard.toString().trim()}\"")
            }
            is LiveText.Event.Said -> said.append(e.text)
            LiveText.Event.Interrupted -> { speech.clear(); runCatching { track?.pause(); track?.flush(); track?.play() } }
            LiveText.Event.TurnDone -> {
                val now = System.currentTimeMillis()
                if (heard.isNotBlank()) LogBus.log("You: ${heard.toString().trim()}")
                if (said.isNotBlank()) LogBus.log("Vajra: ${said.toString().trim()}")
                if (lastHeardAt > 0) LogBus.log("Live timing: words came in over ${lastHeardAt - turnStart} ms; after your last word: " +
                    (if (firstToolAt > 0) "first action ${firstToolAt - lastHeardAt} ms, " else "") +
                    (if (firstAudioAt > 0) "first voice ${firstAudioAt - lastHeardAt} ms, " else "") + "turn done ${now - lastHeardAt} ms")
                // Said it was acting but called no tool: remind it once to actually do it.
                if (LiveText.saidButDidNothing(said.toString(), toolsThisTurn) && !nudged) {
                    nudged = true
                    LogBus.log("Live: it said \"${said.toString().trim().take(50)}\" but did nothing; reminding it to act")
                    ws?.send(LiveText.note(LiveText.NUDGE))
                } else if (heard.isNotBlank()) nudged = false
                heard.setLength(0); said.setLength(0)
                lastHeardAt = 0; firstToolAt = 0; firstAudioAt = 0; toolsThisTurn = 0
            }
            is LiveText.Event.Tools -> tools.also {
                if (firstToolAt == 0L) firstToolAt = System.currentTimeMillis()
                toolsThisTurn += e.calls.size
                LogBus.log("Live: model asked for ${e.calls.joinToString { it.name }}" +
                    (if (lastHeardAt > 0) " ${System.currentTimeMillis() - lastHeardAt} ms after your last word" else ""))
            }.execute {
                val results = e.calls.map { c -> LiveText.Result(c.id, c.name, run(c)) }
                ws?.send(LiveText.toolResponse(results))
            }
            is LiveText.Event.Cancel -> LogBus.log("Vajra Live: step cancelled (you interrupted)")
            is LiveText.Event.GoingAway -> { LogBus.log("Vajra Live: renewing the session"); ws?.close(); if (running) Thread { connect() }.start() }
            is LiveText.Event.Handle -> handle = e.handle
        }
        if (json.contains("\"error\"")) LogBus.log("Vajra Live: ${json.take(200)}")
    }

    // ---------------- tools: the same checked actions the Vajra Agent uses ----------------

    private fun look(): String {
        val els = service.snapshot()
        labels = AgentText.labels(els)
        return "Screen now (${service.currentAppLabel().ifBlank { "home screen" }}):\n" + els.take(3000)
    }

    private fun run(c: LiveText.Call): String = synchronized(screen) {
        if (!running) return "stopped"
        val t0 = System.currentTimeMillis()
        val r = try {
            when (c.name) {
                "look" -> return look()
                "open_link" -> {
                    val url = c.args.optString("url")
                    if (!LiveText.safeUrl(url)) "refused: only web, map and search links"
                    else { service.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "opened" }
                }
                else -> LiveText.toCmd(c)?.let { agent.act(service, it, labels) } ?: "unknown tool ${c.name}"
            }
        } catch (e: Exception) { "failed: ${e.message}" }
        val ta = System.currentTimeMillis()
        // A drawing stroke changes the picture, not the page: no need to wait for it to "settle".
        if (c.name != "draw") service.waitForSettle(1200, 200)
        val tl = System.currentTimeMillis()
        val after = look()
        LogBus.log("Live: ${c.name} ${c.args.toString().take(60)} -> ${r.take(60)} (act ${ta - t0} ms, settle ${tl - ta} ms, read ${System.currentTimeMillis() - tl} ms)")
        lastSig = "" // a fresh picture goes out now
        if (screenChanged.availablePermits() == 0) screenChanged.release()
        "$r\n$after"
    }

    // ---------------- ears: your voice, streamed as you speak ----------------

    @SuppressLint("MissingPermission")
    private fun startMic() = Thread {
        val rate = 16000
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), rate))
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        } catch (_: Exception) { null } ?: return@Thread fail("couldn't open the microphone")
        try {
            if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                android.media.audiofx.AcousticEchoCanceler.create(rec.audioSessionId)?.let { it.enabled = true; echoCancel = true }
            }
            if (android.media.audiofx.NoiseSuppressor.isAvailable()) android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)?.enabled = true
        } catch (_: Exception) {}
        val buf = ByteArray(rate / 25 * 2) // 40 ms
        rec.startRecording()
        try {
            while (running) {
                var n = 0
                while (n < buf.size && running) { val r = rec.read(buf, n, buf.size - n); if (r <= 0) break; n += r }
                if (n < buf.size) break
                if (!ready) continue
                // No echo canceller: don't send while Vajra is talking, so it doesn't hear itself.
                if (!echoCancel && System.currentTimeMillis() - lastSpokeAt < 400) continue
                ws?.send(LiveText.audio(Base64.encodeToString(buf, Base64.NO_WRAP)))
            }
        } finally { runCatching { rec.stop() }; rec.release() }
    }.apply { name = "live-mic"; start() }

    // ---------------- voice: the model's answer, played as it arrives ----------------

    private fun startSpeaker() {
        val rate = 24000
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track = t
        t.play()
        Thread {
            while (running) {
                val pcm = try { speech.take() } catch (_: InterruptedException) { break }
                runCatching { t.write(pcm, 0, pcm.size) }
            }
        }.apply { name = "live-speaker"; isDaemon = true; start() }
    }

    /** Like a speakerphone call: the echo canceller knows what Vajra is saying and removes it from the mic. */
    private fun routeAudio() {
        val a = audio ?: return
        try {
            oldMode = a.mode
            a.mode = AudioManager.MODE_IN_COMMUNICATION
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                a.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { a.setCommunicationDevice(it) }
            } else setSpeaker(a, true)
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun setSpeaker(a: AudioManager, on: Boolean) { a.isSpeakerphoneOn = on }

    private fun restoreAudio() {
        val a = audio ?: return
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31) a.clearCommunicationDevice() else setSpeaker(a, false)
            a.mode = oldMode
        } catch (_: Exception) {}
    }

    // ---------------- eyes: the screen, sent when it changes (at most about once a second) ----------------

    private val screenChanged = java.util.concurrent.Semaphore(0)
    @Volatile private var lastFrameAt = 0L

    /**
     * Event-driven: Android tells Vajra the moment the screen changes; after 120 ms for it to settle, the
     * new picture goes out. Google takes at most about one picture a second, so a change right after a
     * picture waits out the rest of that second (no change is lost: the latest screen is sent).
     */
    private fun startEyes() = Thread {
        service.onScreenChanged = { if (screenChanged.availablePermits() == 0) screenChanged.release() }
        try {
            while (running) {
                screenChanged.tryAcquire(2, java.util.concurrent.TimeUnit.SECONDS) // also re-checks now and then
                if (!running) break
                if (!ready || !prefs.cloudScreenshots) continue
                Thread.sleep(120)
                val wait = 1000 - (System.currentTimeMillis() - lastFrameAt)
                if (wait > 0) Thread.sleep(wait)
                screenChanged.drainPermits()
                try {
                    synchronized(screen) {
                        val tc = System.currentTimeMillis()
                        val sig = service.screenSignature()
                        if (sig == lastSig) return@synchronized
                        lastSig = sig
                        labels = AgentText.labels(service.snapshot())
                        val path = agent.markedScreenshot(service, service.controlIds()) ?: return@synchronized
                        ws?.send(LiveText.picture(Base64.encodeToString(java.io.File(path).readBytes(), Base64.NO_WRAP)))
                        lastFrameAt = System.currentTimeMillis()
                        if (lastFrameAt - tc > 250) LogBus.log("Live: screen picture took ${lastFrameAt - tc} ms to capture")
                    }
                } catch (_: Exception) {}
            }
        } catch (_: InterruptedException) {
        } finally { service.onScreenChanged = null }
    }.apply { name = "live-eyes"; isDaemon = true; start() }
}
