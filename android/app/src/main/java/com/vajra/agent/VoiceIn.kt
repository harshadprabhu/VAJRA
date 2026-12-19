package com.vajra.agent

import android.content.Context
import android.provider.ContactsContract
import java.io.ByteArrayOutputStream

/** Sound helpers for Vajra's ears: WAV wrapping, loudness, and app/contact names as spelling hints. */
object VoiceIn {
    const val RATE = 16000

    /** 16 kHz mono 16-bit PCM -> a WAV file in memory (what the AI listens to). */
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
        val contacts = ArrayList<String>()
        try {
            // Favourites first (Android stopped updating "times contacted" in Android 10, so it can't rank on its own).
            ctx.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                null, null, ContactsContract.Contacts.STARRED + " DESC, " + ContactsContract.Contacts.TIMES_CONTACTED + " DESC")?.use { c ->
                while (c.moveToNext() && contacts.size < 700) c.getString(0)?.takeIf { it.isNotBlank() }?.let { contacts.add(it) }
            }
        } catch (_: Exception) {}
        // Contacts and apps take turns: the hint keeps only the first names, and with apps first (as before) a phone with
        // 60+ apps sent no contact names at all, so names were misheard and the transcriber leaned towards app names.
        val list = EarsText.pickNames(contacts, apps.all().map { it.label }, 700)
        names = list; namesAt = System.currentTimeMillis()
        return list
    }
}
