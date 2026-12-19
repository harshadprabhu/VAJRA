package com.vajra.agent

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt

/**
 * Silent listening for the phone-recogniser fallback (Harshad, Dec 20 2026: "a beep every few seconds, two different
 * sounds"). The phone's recogniser plays a start and an end tone each time it runs, and in a quiet room it gives up after
 * a few seconds and is restarted: an endless beep-beep. While nobody is talking, Vajra listens with its own microphone
 * reader instead (no sound at all) and starts the recogniser only when speech begins. Nothing is recorded or sent:
 * only the loudness of each 20 ms is looked at, on the phone.
 */
class QuietWait(private val mediaPlaying: () -> Boolean = { false }, private val onSpeech: () -> Unit) {
    @Volatile private var on = false
    private var thread: Thread? = null

    val waiting: Boolean get() = on

    @SuppressLint("MissingPermission")
    fun start() {
        if (on) return
        on = true
        thread = Thread({
            val rate = 16000
            val frame = rate / 50 // 20 ms
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), frame * 4))
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            } catch (_: Exception) { null }
            if (rec == null) { on = false; onSpeech(); return@Thread } // can't listen quietly: back to the recogniser
            val vad = EarsText.Vad()
            val buf = ShortArray(frame)
            var heard = false
            var frames = 0
            try {
                rec.startRecording()
                while (on) {
                    // While a video or music plays, only speech close to the phone counts (as for AI ears).
                    if (frames++ % 50 == 0) vad.strict = mediaPlaying()
                    val n = rec.read(buf, 0, frame)
                    if (n <= 0) continue
                    var sum = 0.0
                    for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                    // Vajra's own voice isn't you.
                    if (Speaker.speaking) continue
                    if (vad.feed(sqrt(sum / n)) == EarsText.Vad.Event.START) { heard = true; break }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { rec.stop() }; rec.release()
            }
            val wasOn = on
            on = false
            // The microphone is free again before the recogniser takes it.
            if (heard && wasOn) onSpeech()
        }, "vajra-quiet-wait").apply { isDaemon = true; start() }
    }

    fun stop() {
        on = false
        thread?.join(300); thread = null
    }
}
