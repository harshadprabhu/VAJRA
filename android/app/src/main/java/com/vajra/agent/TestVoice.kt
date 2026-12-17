package com.vajra.agent

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Emulator tests only: turns text into speech audio (16 kHz mono PCM) with the phone's own TTS voice. */
object TestVoice {
    fun speak(ctx: Context, text: String, done: (ByteArray?) -> Unit) {
        val file = File(ctx.cacheDir, "test-speech.wav")
        var tts: TextToSpeech? = null
        tts = TextToSpeech(ctx) { status ->
            val t = tts ?: return@TextToSpeech done(null)
            if (status != TextToSpeech.SUCCESS) { done(null); return@TextToSpeech }
            t.language = java.util.Locale("en", "IN")
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { done(runCatching { to16k(file.readBytes()) }.getOrNull()); t.shutdown() }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { done(null); t.shutdown() }
            })
            t.synthesizeToFile(text, null, file, "vajra-test")
        }
    }

    /** WAV (any rate, mono/stereo, 16-bit) -> 16 kHz mono 16-bit PCM. */
    fun to16k(wav: ByteArray): ByteArray {
        val bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12; var rate = 16000; var ch = 1; var dataAt = 44; var dataLen = wav.size - 44
        while (pos + 8 <= wav.size) {
            val id = String(wav, pos, 4); val len = bb.getInt(pos + 4)
            if (id == "fmt ") { ch = bb.getShort(pos + 10).toInt(); rate = bb.getInt(pos + 12) }
            if (id == "data") { dataAt = pos + 8; dataLen = minOf(len, wav.size - dataAt); break }
            pos += 8 + len
        }
        val frames = dataLen / (2 * ch)
        val src = ShortArray(frames) { i -> bb.getShort(dataAt + i * 2 * ch) }
        val outN = (frames.toLong() * 16000 / rate).toInt()
        val out = ByteBuffer.allocate(outN * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until outN) {
            val x = i.toDouble() * rate / 16000; val a = x.toInt().coerceAtMost(frames - 1); val b = (a + 1).coerceAtMost(frames - 1)
            out.putShort((src[a] + (src[b] - src[a]) * (x - a)).toInt().toShort())
        }
        return out.array()
    }
}
