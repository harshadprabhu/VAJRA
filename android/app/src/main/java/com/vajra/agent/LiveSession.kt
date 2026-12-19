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
    private val speech = LinkedBlockingQueue<ByteArray>()
    @Volatile private var taskRunning = false
    private val reactive = Reactive(service)
    @Volatile private var mutedNoted = false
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
            w.send(LiveText.setup(model(), handle, try { VoiceIn.names(service, service.apps) } catch (_: Exception) { emptyList() }))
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
                if (track == null) { routeAudio(); startSpeaker(); startMic() }
            }
            is LiveText.Event.Speech -> {
                // One voice at a time: while Vajra is doing a task (and may be asking you something), Gemini stays quiet.
                // It speaks again when the task's result comes back.
                if (taskRunning) { if (!mutedNoted) { mutedNoted = true; LogBus.log("Live: kept quiet while the task runs (Vajra asks its own questions)") }; continue }
                lastSpokeAt = System.currentTimeMillis()
                if (firstAudioAt == 0L) firstAudioAt = lastSpokeAt
                speech.put(Base64.decode(e.pcm24kB64, Base64.DEFAULT))
            }
            is LiveText.Event.Heard -> {
                // Vajra's own voice reaching the mic is not you: don't take it as an answer or a request ("stop" still is).
                if ((Speaker.speaking || System.currentTimeMillis() - Speaker.lastSpokeAt < 400) &&
                    !Regex("^\\W*(?:stop|cancel|ruko|bas)\\b", RegexOption.IGNORE_CASE).containsMatchIn(e.text)) continue
                if (heard.isEmpty()) turnStart = System.currentTimeMillis()
                lastHeardAt = System.currentTimeMillis()
                heard.append(e.text)
                // Act while you talk: a finished, safe part of your sentence runs now, before you finish.
                if (!taskRunning && !Agent.get(service).running) reactive.feedLater(heard.toString())
                // "Stop" while the agent is working stops it at once (the voice model waits for the task's result).
                if (Agent.get(service).running && Regex("^\\W*(?:stop|cancel|ruko|ruk ja|bas|wait|enough)\\b", RegexOption.IGNORE_CASE).containsMatchIn(heard)) {
                    Agent.get(service).stop(); LogBus.log("Live: you said stop")
                }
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
                heard.setLength(0); said.setLength(0)
                reactive.dropLater() // a turn that ended without a task: what ran early isn't carried into the next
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

    // ---------------- the one tool: hand the task to the action agent ----------------

    /**
     * The voice model never taps. It hands the whole request to Vajra's normal engine (instant rules, then
     * the Vajra Agent on the screen with your chosen AI), waits, and gets back one clear result to say.
     */
    private fun run(c: LiveText.Call): String {
        if (!running) return "stopped"
        if (c.name != "do_task") return "unknown tool ${c.name}"
        val task = c.args.optString("task").trim().ifBlank { return "No task given." }
        val t0 = System.currentTimeMillis()
        LogBus.log("Live: task -> \"$task\"")
        // Your own words go along verbatim, so the task card copies the exact text to send, not the voice model's retelling.
        val words = heard.toString().trim()
        // Parts already done while you were talking: only the rest goes to the agent. Your words can arrive a moment after
        // the voice model's call: wait until they've stopped coming (at most 1 s), so the last part isn't cut short.
        if (Prefs(service).actWhileTalking) {
            val w0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - lastHeardAt < 500 && System.currentTimeMillis() - w0 < 1000) Thread.sleep(100)
            val (rest, doneNow, acted) = reactive.finishInOrder(heard.toString().trim().ifBlank { words })
            if (!acted) return runTask(task, words, t0)
            val doneText = doneNow.joinToString("; ")
            LogBus.log("Live: done while you talked: ${doneText.ifBlank { "nothing" }}; left: ${rest.ifBlank { "nothing" }}")
            if (rest.isBlank()) return "Task finished. Result: Done: $doneText."
            taskRunning = true; mutedNoted = false
            val r2 = try { Agent.get(service).runAndWait(rest) ?: "Another task is still running; say stop first." } finally { taskRunning = false; speech.clear() }
            LogBus.log("Live: task done in ${System.currentTimeMillis() - t0} ms: ${r2.take(80)}")
            return "Task finished. Result: " + (if (doneText.isNotBlank()) "Done: $doneText. Then: " else "") + r2
        }
        return runTask(task, words, t0)
    }

    /** The normal way: the voice model's task plus your exact words go to the agent. */
    private fun runTask(task: String, words: String, t0: Long): String {
        val full = if (words.length > 3 && !task.contains(words, ignoreCase = true)) "$task\n(Your exact words: \"$words\")" else task
        taskRunning = true; mutedNoted = false
        val r = try { Agent.get(service).runAndWait(full) ?: "Another task is still running; say stop first." } finally { taskRunning = false; speech.clear() }
        LogBus.log("Live: task done in ${System.currentTimeMillis() - t0} ms: ${r.take(80)}")
        return "Task finished. Result: $r"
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
                // Vajra's own spoken question isn't covered by the echo canceller (another audio stream): don't send it.
                if (Speaker.speaking || System.currentTimeMillis() - Speaker.lastSpokeAt < 300) continue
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

}
