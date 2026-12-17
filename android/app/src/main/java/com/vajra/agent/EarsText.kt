package com.vajra.agent

/**
 * The pure parts of Vajra's AI ears (unit-tested): telling speech from silence, and what to tell the
 * AI so it spells your apps and contacts right.
 */
object EarsText {
    /** 20 ms frames at 16 kHz. */
    const val FRAME = 320

    enum class Event { START, END }

    /**
     * Voice activity detection by loudness against the room's own noise floor (learned while quiet).
     * Speech starts after 60 ms clearly above the floor; it ends after [endMs] of quiet, so a short pause
     * mid-sentence ("text on WhatsApp ... to Prajwal") doesn't cut you off.
     */
    class Vad(private val endMs: Int = 750, private val minSpeechMs: Int = 250) {
        var floor = 200.0
            private set
        var speaking = false
            private set
        private var loud = 0
        private var quiet = 0
        private var speechFrames = 0

        private var frames = 0

        fun feed(level: Double): Event? {
            // The first 300 ms only learn the room (fast), so a noisy room doesn't count as speech.
            if (frames < 15) { frames++; floor = if (frames == 1) level else floor * 0.7 + level * 0.3; return null }
            val startAt = maxOf(450.0, floor * 3.0)
            val keepAt = maxOf(300.0, floor * 2.0)
            if (!speaking) {
                if (level > startAt) {
                    loud++
                    if (loud >= 3) { speaking = true; quiet = 0; speechFrames = loud; loud = 0; return Event.START }
                } else {
                    loud = 0
                    floor = floor * 0.95 + level * 0.05 // learn the room while it's quiet
                }
                return null
            }
            speechFrames++
            if (level > keepAt) quiet = 0 else quiet++
            if (quiet * 20 >= endMs) {
                speaking = false; quiet = 0
                val long = (speechFrames - endMs / 20) * 20 >= minSpeechMs
                speechFrames = 0
                return if (long) Event.END else null.also { /* a click or cough: ignore */ }
            }
            return null
        }
    }

    /** What the transcriber gets as a hint: the kind of speech, plus names it should spell exactly. */
    fun hint(names: List<String>): String {
        val list = names.map { it.trim() }.filter { it.length in 2..30 }.distinct().take(60)
        return "A voice command to a phone assistant, in Indian English, sometimes with Hindi words written in English letters. " +
            "Names that may come up: " + list.joinToString(", ") + "."
    }

    /** Whisper sometimes returns the hint itself, or filler, when it heard nothing real. */
    fun clean(text: String, hint: String): String {
        val t = text.trim().trim('"').replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return ""
        if (hint.contains(t, ignoreCase = true) && t.length > 20) return ""
        if (Regex("^(?:thank you\\.?|thanks for watching\\.?|you|\\.+|bye\\.?|subtitles by.*)$", RegexOption.IGNORE_CASE).matches(t)) return ""
        return t.trimEnd('.')
    }
}
