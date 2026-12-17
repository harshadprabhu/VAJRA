package com.vajra.agent

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.ContactsContract
import android.speech.RecognizerIntent
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Vajra's own ears. Vajra records the microphone itself and streams the sound live into the phone's
 * recogniser (Android 13+ lets an app hand it the audio), so recognition is as quick as before, but
 * Vajra also keeps a copy of what you said. When the recogniser isn't sure, the on-phone Gemma model
 * listens to that same copy. If the phone's recogniser won't take Vajra's audio, Vajra notices and
 * goes back to letting the recogniser use the microphone directly.
 */
class VoiceIn(private val context: Context) {
    companion object {
        const val RATE = 16000
        /**
         * Off by default: on real phones (Samsung, Pixel) and the emulator the recogniser often ignores the
         * audio Vajra hands it and hears silence, so nothing you said got through (vajra-49 bug, Dec 2026).
         * The recogniser now uses the microphone itself, which always works.
         */
        @Volatile var supported = false
        @Volatile private var refusals = 0

        /** After the main recogniser refuses our audio, try the on-device one (it accepts audio on Android 13+). */
        @Volatile var useOnDevice = false

        fun refused() {
            refusals++
            when {
                !useOnDevice && Build.VERSION.SDK_INT >= 33 -> { useOnDevice = true; LogBus.log("Voice: switching to the phone's on-device recogniser so Vajra can keep a copy of your words.") }
                supported -> { supported = false; useOnDevice = false; LogBus.log("Voice: this phone's recognisers won't take Vajra's audio; using the microphone directly (no second listen).") }
            }
        }
        fun accepted() { refusals = 0 }

        /** 16 kHz mono 16-bit PCM -> a WAV file in memory (what Gemma listens to). */
        fun wav(pcm: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(pcm.size + 44)
            fun i32(v: Int) { out.write(v and 255); out.write((v shr 8) and 255); out.write((v shr 16) and 255); out.write((v shr 24) and 255) }
            fun i16(v: Int) { out.write(v and 255); out.write((v shr 8) and 255) }
            out.write("RIFF".toByteArray()); i32(36 + pcm.size); out.write("WAVE".toByteArray())
            out.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(RATE); i32(RATE * 2); i16(2); i16(16)
            out.write("data".toByteArray()); i32(pcm.size); out.write(pcm)
            return out.toByteArray()
        }

        /** Loudness of 16-bit PCM (0..32767), to tell speech from silence. */
        fun rms(pcm: ByteArray, from: Int = 0, to: Int = pcm.size): Double {
            var sum = 0.0; var n = 0
            var i = from
            while (i + 1 < to) { val v = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 255)).toShort().toDouble(); sum += v * v; n++; i += 2 }
            return if (n == 0) 0.0 else Math.sqrt(sum / n)
        }

        // App and contact names, so recognition can favour words you actually use.
        @Volatile private var names: List<String> = emptyList()
        @Volatile private var namesAt = 0L
        fun names(ctx: Context, apps: AppFinder): List<String> {
            if (System.currentTimeMillis() - namesAt < 10 * 60_000 && names.isNotEmpty()) return names
            val list = ArrayList<String>()
            list += apps.all().map { it.label }.distinct()
            try {
                ctx.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                    null, null, ContactsContract.Contacts.TIMES_CONTACTED + " DESC")?.use { c ->
                    while (c.moveToNext() && list.size < 700) c.getString(0)?.takeIf { it.isNotBlank() }?.let { list.add(it) }
                }
            } catch (_: Exception) {}
            names = list; namesAt = System.currentTimeMillis()
            return list
        }
    }

    private var record: AudioRecord? = null
    private var pipeOut: OutputStream? = null
    private var thread: Thread? = null
    private val copy = ByteArrayOutputStream()
    @Volatile private var running = false
    @Volatile private var feed: ByteArray? = null

    /** For tests: speak these 16 kHz PCM samples instead of the microphone (the emulator has no mic). */
    fun useRecording(pcm: ByteArray) { feed = pcm }

    /**
     * Puts Vajra's audio into the recogniser intent and starts recording. False = can't (old Android,
     * microphone busy, recogniser refused before): the recogniser should use the microphone itself.
     */
    @SuppressLint("MissingPermission")
    fun attach(intent: Intent): Boolean {
        if (!supported) return false
        stop()
        copy.reset()
        val test = feed
        val rec = if (test != null) null else try {
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE)).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        } catch (_: Exception) { null }
        if (test == null && rec == null) return false
        val pipe = ParcelFileDescriptor.createPipe()
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
        val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
        pipeOut = out; record = rec; running = true
        thread = Thread {
            val buf = ByteArray(RATE / 10 * 2) // 100 ms
            try {
                if (test != null) {
                    // Real-time pace, then a second of silence so the recogniser hears the end.
                    var i = 0
                    while (running && i < test.size) {
                        val n = minOf(buf.size, test.size - i)
                        out.write(test, i, n); synchronized(copy) { copy.write(test, i, n) }
                        i += n; Thread.sleep(100)
                    }
                    val quiet = ByteArray(buf.size)
                    repeat(15) { if (running) { out.write(quiet); Thread.sleep(100) } }
                    feed = null
                } else {
                    rec!!.startRecording()
                    while (running) {
                        val n = rec.read(buf, 0, buf.size)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        synchronized(copy) { if (copy.size() < RATE * 2 * 15) copy.write(buf, 0, n) } // keep up to 15 s
                    }
                }
            } catch (_: Exception) {
                // The recogniser closed its end (it heard the end of speech): that's normal.
            } finally {
                try { rec?.stop() } catch (_: Exception) {}
                try { out.close() } catch (_: Exception) {}
            }
        }.apply { name = "vajra-mic"; start() }
        return true
    }

    /** What was just said, as WAV, if it contained speech (else null). */
    fun lastSpeech(): ByteArray? {
        val pcm = synchronized(copy) { copy.toByteArray() }
        if (pcm.size < RATE / 2) return null // under 0.25 s
        // Speech is clearly louder than the quietest part (the room).
        val win = RATE / 10 * 2
        val levels = (0 until pcm.size / win).map { rms(pcm, it * win, (it + 1) * win) }
        if (levels.isEmpty()) return null
        val floor = levels.sorted()[levels.size / 5]
        if (levels.max() < maxOf(400.0, floor * 3)) return null
        return wav(pcm)
    }

    fun stop() {
        running = false
        try { record?.release() } catch (_: Exception) {}
        record = null
        try { pipeOut?.close() } catch (_: Exception) {}
        pipeOut = null
    }
}
