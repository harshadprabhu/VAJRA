package com.vajra.agent

/**
 * The pure parts of Vajra's AI ears (unit-tested): telling speech from silence, and what to tell the
 * AI so it spells your apps and contacts right.
 */
object EarsText {
    /** 20 ms frames at 16 kHz. */
    const val FRAME = 320

    enum class Event { START, END }

    /** Freefall's early transcription: after this much quiet, what was said so far is written down at once. */
    const val EARLY_PAUSE_MS = 250

    /**
     * Freefall's "is the request already complete?", done by Vajra's own rules instead of an AI call: a short
     * sentence that the instant rules fully understand ("pause", "volume up", "open WhatsApp"), not ending in a word
     * that promises more ("and", "to", "then"). Only then does Vajra act before the 750 ms end-of-speech wait.
     */
    fun completeNow(text: String, plan: List<String>): Boolean {
        val t = text.trim().trimEnd('.', '!', '?', ',')
        if (t.isEmpty() || t.split(Regex("\\s+")).size > 7) return false
        if (Regex("\\b(?:and|then|to|with|on|in|for|the|a|an|my|of|or|but|also|aur|ko|se|par|pe)$", RegexOption.IGNORE_CASE).containsMatchIn(t)) return false
        // Never early for anything that carries your words (a message, a search, a song name, a note, a call):
        // a pause mid-message must not send half of it.
        return plan.isNotEmpty() && plan.all { it.startsWith("everyday:") || it.startsWith("intent:") || it.startsWith("inapp:") } &&
            plan.none { !it.startsWith("intent:open(") && Regex("(?:q|what|text|body|message|name|who|to|query|title|note)=|\\b(?:call|sms|message|email|note|type|search|send|post|play_media|open_and_play)", RegexOption.IGNORE_CASE).containsMatchIn(it) }
    }

    /**
     * Voice activity detection by loudness against the room's own noise floor (learned while quiet).
     * Speech starts after 60 ms clearly above the floor; it ends after [endMs] of quiet, so a short pause
     * mid-sentence ("text on WhatsApp ... to Prajwal") doesn't cut you off.
     */
    class Vad(private val endMs: Int = 750, private val minSpeechMs: Int = 250) {
        /** Set while a video or music is playing: speech must stand out more from the sound (near the phone). */
        @Volatile var strict = false
        /** Loudest moment of the current speech, to judge how near the speaker was. */
        var peak = 0.0
            private set
        var floor = 200.0
            private set
        var speaking = false
            private set
        /** How long it has been quiet inside the current speech (ms): Freefall transcribes early at 250 ms. */
        val quietMs: Int get() = if (speaking) quiet * 20 else 0
        private var loud = 0
        private var quiet = 0
        private var speechFrames = 0

        private var frames = 0

        fun feed(level: Double): Event? {
            // The first 300 ms only learn the room (fast), so a noisy room doesn't count as speech.
            if (frames < 15) { frames++; floor = if (frames == 1) level else floor * 0.7 + level * 0.3; return null }
            val startAt = maxOf(450.0, floor * if (strict) 5.0 else 3.0)
            val keepAt = maxOf(300.0, floor * 2.0)
            if (!speaking) {
                if (level > startAt) {
                    loud++
                    if (loud >= 3) { speaking = true; quiet = 0; speechFrames = loud; loud = 0; peak = level; return Event.START }
                } else {
                    loud = 0
                    floor = floor * 0.95 + level * 0.05 // learn the room while it's quiet
                }
                return null
            }
            speechFrames++
            if (level > peak) peak = level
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

    /** How far the speech stood above the room, in decibels. A person talking to the phone is usually 15+ dB. */
    fun snrDb(peak: Double, floor: Double): Double = 20 * Math.log10(maxOf(peak, 1.0) / maxOf(floor, 1.0))

    enum class Verdict { ACCEPT, IGNORE }

    /**
     * Was this said TO Vajra? Assistants call this "device-directed speech detection". With nothing playing,
     * yes. While a video or music plays (its dialogue reaches the mic too): yes if it starts with "Vajra",
     * or is a known command spoken close to the phone; far-away or long speech is ignored; anything else
     * counts only when spoken clearly close to the phone (18 dB above the room).
     */
    fun directed(text: String, mediaPlaying: Boolean, wakeWord: Boolean, knownCommand: Boolean, snrDb: Double): Verdict {
        if (wakeWord) return Verdict.ACCEPT
        if (!mediaPlaying) return Verdict.ACCEPT
        val words = text.trim().split(Regex("\\s+")).size
        if (snrDb < 10) return Verdict.IGNORE                // far away: the TV or the video, not you at the phone
        if (knownCommand && words <= 8) return Verdict.ACCEPT // "pause", "volume down", "open WhatsApp"
        if (words > 40) return Verdict.IGNORE                 // a long speech is dialogue
        return if (snrDb >= 18) Verdict.ACCEPT else Verdict.IGNORE
    }

    /** Contacts and app names taking turns (contact first), without repeats, so a short hint holds some of each. */
    fun pickNames(contacts: List<String>, apps: List<String>, max: Int): List<String> {
        fun ok(s: String) = s.trim().length in 2..30
        val c = contacts.map { it.trim() }.filter(::ok).distinct(); val a = apps.map { it.trim() }.filter(::ok).distinct()
        val out = LinkedHashSet<String>()
        var i = 0
        while (out.size < max && (i < c.size || i < a.size)) {
            c.getOrNull(i)?.let { out.add(it) }; if (out.size < max) a.getOrNull(i)?.let { out.add(it) }; i++
        }
        return out.toList()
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
