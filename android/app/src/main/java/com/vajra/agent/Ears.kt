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
 * your contacts' and apps' names as spelling hints. While you're still talking it transcribes what it has
 * so far (on a fast AI) so Vajra can get ready early. Used instead of the phone's recogniser, which drops
 * words ("excellent draw" -> "excellent").
 */
class Ears(
    private val service: VajraService,
    private val onStart: () -> Unit,
    private val onPartial: (String) -> Unit,
    private val onFinal: (text: String, msAfterYouStopped: Long, who: String, snrDb: Double) -> Unit,
    private val onFail: (String) -> Unit,
) {
    @Volatile var running = false
        private set
    @Volatile private var paused = false
    private var thread: Thread? = null
    private val partialWorker = Executors.newSingleThreadExecutor()
    private val finalWorker = Executors.newCachedThreadPool()
    @Volatile private var partialBusy = false
    @Volatile private var utterance = 0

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
            var lastPartialBytes = 0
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
                            preroll.clear(); lastPartialBytes = 0; utterance++
                            onStart()
                        }
                        continue
                    }
                    s.write(copy)
                    val tooLong = s.size() >= rate * 2 * 20
                    if (event == EarsText.Event.END || tooLong) {
                        val pcm = s.toByteArray(); speech = null
                        finish(pcm, utterance, EarsText.snrDb(vad.peak, vad.floor))
                        if (tooLong) vad = EarsText.Vad()
                    } else if (!vad.speaking) {
                        speech = null // a cough or click, not speech
                    } else if (s.size() - lastPartialBytes >= rate * 2 * 16 / 10) { // every 1.6 s of talking
                        lastPartialBytes = s.size()
                        partial(s.toByteArray(), utterance)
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

    private fun hint() = EarsText.hint(VoiceIn.names(service, service.apps))

    /** While you're still talking: what you've said so far, on a fast AI, only with budget to spare. */
    private fun partial(pcm: ByteArray, id: Int) {
        if (partialBusy) return
        val prefs = Prefs(service)
        val p = Stt.providers(prefs).firstOrNull { it != Providers.GEMINI } ?: return // Gemini is too slow for this
        if (!Stt.budget(p).canUse(System.currentTimeMillis(), reserve = 4)) return
        partialBusy = true
        partialWorker.execute {
            try {
                val text = Stt.transcribe(prefs, p, VoiceIn.wav(pcm), hint())
                if (text.isNotBlank() && id == utterance) onPartial(text)
            } catch (_: Exception) {
            } finally { partialBusy = false }
        }
    }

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
