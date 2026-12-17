package com.vajra.agent

/**
 * Choosing what you actually said (pure, unit-tested).
 *
 * The recogniser returns several guesses ("open insta", "open in star", "opening star"), each with a
 * confidence. Vajra doesn't blindly take the first: a guess that is a command Vajra understands, or that
 * names an app or contact you really have, is far more likely to be right. When two guesses are close and
 * acting on the wrong one would matter, Vajra says it isn't sure instead of guessing.
 */
object SpeechPick {
    data class Heard(val text: String, val confidence: Float = -1f)
    data class Choice(val text: String, val sure: Boolean, val runnerUp: String?, val why: String)

    private fun words(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** True if [name] (an app or contact) appears as whole words in [text]. */
    fun mentions(text: String, name: String): Boolean {
        val t = " " + words(text).joinToString(" ") + " "
        val n = words(name).joinToString(" ")
        return n.length >= 3 && t.contains(" $n ")
    }

    /**
     * [understood]: does Vajra have a ready-made rule for this text (no AI needed)?
     * [names]: installed app names and contact names.
     */
    fun pick(hyps: List<Heard>, names: List<String>, understood: (String) -> Boolean): Choice? {
        val cands = hyps.map { it.copy(text = it.text.trim()) }.filter { it.text.isNotEmpty() }.distinctBy { it.text.lowercase() }
        if (cands.isEmpty()) return null
        val scored = cands.mapIndexed { i, h ->
            // Recognisers that give no confidence: trust the order they come in.
            var s = if (h.confidence >= 0f) h.confidence.toDouble() else 0.9 - i * 0.15
            val why = ArrayList<String>()
            if (understood(h.text)) { s += 0.35; why.add("a known command") }
            if (names.any { mentions(h.text, it) }) { s += 0.30; why.add("names your app/contact") }
            if (i == 0) s += 0.05
            Triple(h, s, why)
        }.sortedByDescending { it.second }
        val best = scored[0]
        val second = scored.getOrNull(1)
        val gap = best.second - (second?.second ?: 0.0)
        // Only one guess names something you really have, or only one is a command Vajra knows: that's the one.
        val onlyNamer = scored.count { "names your app/contact" in it.third } == 1 && "names your app/contact" in best.third
        val onlyKnown = scored.count { "a known command" in it.third } == 1 && "a known command" in best.third
        val sure = second == null || gap >= 0.25 || best.first.confidence >= 0.88 || onlyNamer || onlyKnown ||
            // Different words but the same meaning to Vajra ("open youtube" / "open you tube") are not a doubt.
            normal(best.first.text) == normal(second.first.text)
        return Choice(best.first.text, sure, second?.first?.text, best.third.joinToString(", ").ifEmpty { "best guess" })
    }

    private fun normal(s: String) = words(s).joinToString("")

    /** Acting on a wrong guess of these would matter (opening, sending, calling, paying...): check first. */
    fun consequential(text: String) = Regex(
        "^(?:open|launch|start|call|dial|message|text|send|whatsapp|pay|buy|order|book|delete|remove|post|reply|share|email|mail)\\b|\\bkholo\\b|\\bbhejo\\b|\\bkaro\\b",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(text.trim())
}
