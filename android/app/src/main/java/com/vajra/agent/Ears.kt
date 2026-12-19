package com.vajra.agent

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Vajra's AI ears: Vajra records the microphone itself, notices when you start and stop talking, and has
 * an AI (Groq Whisper, Mistral Voxtral or Gemini, with your key) write down exactly what you said, with
 * your contacts' and apps' names as spelling hints. Used instead of the phone's recogniser, which drops
 * words ("excellent draw" -> "excellent").
 */
class Ears(
    private val service: VajraService,
    private val onStart: () -> Unit,
    private val onFinal: (text: String, msAfterYouStopped: Long, who: String, snrDb: Double) -> Unit,
    private val onFail: (String) -> Unit,
    /** Is this already a whole command the instant rules understand? Then Vajra acts in the pause, not after it. */
    private val isComplete: (String) -> Boolean = { false },
    /** What you've said so far (each pause's early transcript), for acting while you talk. */
    private val onPartial: (String) -> Unit = {},
) {
    @Volatile var running = false
        private set
    @Volatile private var paused = false
    private var thread: Thread? = null
    private val finalWorker = Executors.newCachedThreadPool()
    @Volatile private var utterance = 0

    // ---- Freefall's early transcription (audio/early.py), for this utterance ----
    /** Bytes of the recording the early transcript covers (0 = none running). */
    @Volatile private var earlyLen = 0
    /** Only quiet came after the early snapshot (still true = the early transcript is the whole request). */
    @Volatile private var earlyValid = false
    @Volatile private var earlyText: String? = null
    @Volatile private var earlyBusy = false
    @Volatile private var deliveredEarly = false
    @Volatile private var earlyAt = 0L

    private fun resetEarly() { earlyLen = 0; earlyValid = false; earlyText = null; deliveredEarly = false }

    /** 250 ms of quiet: write down what was said so far, now. If you stay quiet, that IS the answer. */
    private fun startEarly(pcm: ByteArray, id: Int, snr: Double) {
        val prefs = Prefs(service)
        val p = Stt.providers(prefs).firstOrNull { Stt.budget(it).canUse(System.currentTimeMillis()) } ?: return
        earlyLen = pcm.size; earlyValid = true; earlyText = null; earlyBusy = true; earlyAt = System.currentTimeMillis()
        val wav = VoiceIn.wav(pcm); val hint = hint()
        finalWorker.execute {
            val text = try { Stt.transcribe(prefs, p, wav, hint, LlmClient.Cancel()) } catch (_: Exception) { null }
            earlyBusy = false
            if (id != utterance || text.isNullOrBlank()) return@execute
            earlyText = text
            if (!deliveredEarly) try { onPartial(text) } catch (_: Exception) {}
            // Still quiet, and it's a complete instant command: act now instead of after the end-of-speech wait.
            if (earlyValid && !deliveredEarly && isComplete(text)) {
                deliveredEarly = true
                LogBus.log("Ears: acted in the pause (${System.currentTimeMillis() - earlyAt} ms after you paused): $text")
                onFinal(text, System.currentTimeMillis() - earlyAt, Providers.info(p).name + " (early)", snr)
            }
        }
    }

    /** Vajra is talking: don't listen to itself. */
    fun pause(on: Boolean) { paused = on }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true
        thread = Thread {
            val rate = VoiceIn.RATE
            val rec = try {
                val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                // The "call" microphone: the phone's echo canceller removes what its own speaker is playing
                // (a video's dialogue), and noise suppression lowers the room. Same idea as on a phone call.
                AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate * 2)).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            } catch (_: Exception) { null }
            if (rec == null) { running = false; onFail("Couldn't open the microphone"); return@Thread }
            try {
                if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) android.media.audiofx.AcousticEchoCanceler.create(rec.audioSessionId)?.enabled = true
                if (android.media.audiofx.NoiseSuppressor.isAvailable()) android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)?.enabled = true
            } catch (_: Exception) {}
            val audio = service.getSystemService(android.media.AudioManager::class.java)
            val frame = ByteArray(EarsText.FRAME * 2)
            val preroll = ArrayDeque<ByteArray>()
            var vad = EarsText.Vad()
            var speech: ByteArrayOutputStream? = null
            var wasPaused = false
            try {
                rec.startRecording()
                while (running) {
                    var n = 0
                    while (n < frame.size && running) { val r = rec.read(frame, n, frame.size - n); if (r <= 0) break; n += r }
                    if (n < frame.size) break
                    if (paused) { wasPaused = true; continue }
                    if (wasPaused) { wasPaused = false; vad = EarsText.Vad(); speech = null; preroll.clear() }
                    if (speech == null) vad.strict = audio?.isMusicActive == true
                    val event = vad.feed(VoiceIn.rms(frame))
                    val copy = frame.copyOf()
                    val s = speech
                    if (s == null) {
                        preroll.addLast(copy); if (preroll.size > 15) preroll.removeFirst() // 300 ms before you started
                        if (event == EarsText.Event.START) {
                            speech = ByteArrayOutputStream().also { out -> preroll.forEach { out.write(it) } }
                            preroll.clear(); utterance++; resetEarly()
                            onStart()
                        }
                        continue
                    }
                    s.write(copy)
                    // You went on talking: the early transcript is only part of the request.
                    if (earlyLen > 0 && earlyValid && vad.speaking && vad.quietMs == 0) earlyValid = false
                    if (vad.speaking && vad.quietMs >= EarsText.EARLY_PAUSE_MS && !earlyValid && !earlyBusy && !deliveredEarly)
                        startEarly(s.toByteArray(), utterance, EarsText.snrDb(vad.peak, vad.floor))
                    val tooLong = s.size() >= rate * 2 * 20
                    if (event == EarsText.Event.END || tooLong) {
                        val pcm = s.toByteArray(); speech = null
                        val snr = EarsText.snrDb(vad.peak, vad.floor)
                        when {
                            // Already acted in the pause, and nothing more was said: done.
                            deliveredEarly && earlyValid -> {}
                            // Acted early, then you said more: only the new part is a new request.
                            deliveredEarly -> if (pcm.size - earlyLen > rate * 2 * 4 / 10) finish(pcm.copyOfRange(earlyLen, pcm.size), utterance, snr)
                            // You stayed quiet after the early snapshot: its transcript is the answer (often ready already).
                            earlyValid -> finishEarly(pcm, utterance, snr)
                            else -> finish(pcm, utterance, snr)
                        }
                        resetEarly()
                        if (tooLong) vad = EarsText.Vad()
                    } else if (!vad.speaking) {
                        speech = null // a cough or click, not speech
                    }
                }
            } catch (e: Exception) {
                onFail(e.message ?: "microphone error")
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                rec.release()
                running = false
            }
        }.apply { name = "vajra-ears"; start() }
    }

    fun stop() { running = false }

    /** The early transcript covers everything you said: use it (waiting a moment if it's still coming), else the full one. */
    private fun finishEarly(pcm: ByteArray, id: Int, snr: Double) {
        val stoppedAt = System.currentTimeMillis()
        finalWorker.execute {
            while (earlyBusy && earlyText == null && System.currentTimeMillis() - stoppedAt < 4000) Thread.sleep(15)
            val t = earlyText
            if (t != null && id == utterance) {
                LogBus.log("Ears: early transcript used (saved the wait after you stopped)")
                onFinal(t, System.currentTimeMillis() - stoppedAt, "early", snr)
            } else finish(pcm, id, snr)
        }
    }

    private fun hint() = EarsText.hint(VoiceIn.names(service, service.apps))

    /**
     * You've stopped: the whole recording to the best AI; if it hasn't answered in 1.8 s, the next one is
     * asked too and the first answer wins (a hedged request, as in the Conductor).
     */
    private fun finish(pcm: ByteArray, id: Int, snr: Double) {
        val stoppedAt = System.currentTimeMillis()
        val prefs = Prefs(service)
        val now = System.currentTimeMillis()
        val order = Stt.providers(prefs).sortedBy { if (Stt.budget(it).canUse(now)) 0 else 1 }
        if (order.isEmpty()) { onFail("No AI that can listen is connected"); return }
        val wav = VoiceIn.wav(pcm)
        val hint = hint()
        finalWorker.execute {
            val won = AtomicReference<Pair<String, String>?>(null)
            val errors = java.util.concurrent.ConcurrentHashMap<String, String>()
            val cancels = java.util.concurrent.ConcurrentHashMap<String, LlmClient.Cancel>()
            fun ask(p: String) {
                val c = LlmClient.Cancel(); cancels[p] = c
                finalWorker.execute {
                    try { val text = Stt.transcribe(prefs, p, wav, hint, c); won.compareAndSet(null, text to p) }
                    catch (e: Exception) { if (!c.cancelled) errors[p] = e.message ?: "error" }
                }
            }
            val first = order[0]
            val second = order.getOrNull(1)
            ask(first)
            var t = System.currentTimeMillis()
            while (won.get() == null && !errors.containsKey(first) && System.currentTimeMillis() - t < 1800) Thread.sleep(20)
            var asked = 1
            if (won.get() == null && second != null) { ask(second); asked = 2 }
            t = System.currentTimeMillis()
            while (won.get() == null && errors.size < asked && System.currentTimeMillis() - t < 12_000) Thread.sleep(20)
            val r = won.get()
            cancels.forEach { (p, c) -> if (r?.second != p) c.cancel() }
            if (r == null) onFail(errors.entries.joinToString("; ") { "${Providers.info(it.key).name}: ${it.value.take(60)}" }.ifBlank { "no answer" })
            else onFinal(r.first, System.currentTimeMillis() - stoppedAt, Providers.info(r.second).name, snr)
        }
    }
}
