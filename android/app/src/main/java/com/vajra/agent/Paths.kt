package com.vajra.agent

/**
 * Muscle memory (pure, unit-tested). When a task works, its steps are kept in a general form: names and words from
 * the task card become slots, so "message Prajwal: hi" teaches "message Madhura: see you" too. Next time the same kind
 * of task runs straight from memory with no AI, each step checked as it goes; any surprise hands back to the agent.
 */
object Paths {
    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\b(?:a|an|the|my|to|on|in|via|using)\\b"), " ").replace(Regex("\\s+"), " ").trim()

    /** The kind of task, from the card's actions and apps (not your wording): same kind, same path. */
    fun key(card: TaskCard.Card): String = card.steps.joinToString(";") { norm(it.action) + "|" + norm(it.app) }

    /** Slot name -> value, from the card ({target1}, {text1}, {search1}...). */
    fun slots(card: TaskCard.Card): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        card.steps.forEachIndexed { i, s ->
            if (s.text.isNotBlank()) out["{text${i + 1}}"] = s.text
            if (s.search.isNotBlank()) out["{search${i + 1}}"] = s.search
            if (s.target.isNotBlank()) out["{target${i + 1}}"] = s.target
        }
        return out
    }

    /** A label or text with any slot value in it replaced by the slot ("Prajwal Bakshi, 2 unread" -> "{target1}"). */
    private fun generalise(x: String, slots: Map<String, String>): String {
        // Longest values first, so a message that contains the name stays the message.
        for ((k, v) in slots.entries.sortedByDescending { it.value.length }) {
            if (v.length >= 2 && x.equals(v, ignoreCase = true)) return k
            if (v.length >= 3 && x.contains(v, ignoreCase = true)) return k
        }
        return x
    }

    private fun q(x: String) = x.replace("\"", "'")

    /**
     * One executed command, written so it can run again on a fresh screen (by names, not numbers). Null when it
     * can't be replayed safely (positions, drawings, unlabelled elements): such paths aren't kept.
     */
    fun step(cmd: AgentText.Cmd, labels: Map<Int, String>, slots: Map<String, String>): String? {
        fun label(id: Int) = labels[id]?.takeIf { it.isNotBlank() && it != "(no label)" }
        return when (cmd) {
            is AgentText.Cmd.Tap -> label(cmd.id)?.let { (if (cmd.long) "long press" else "tap") + " @\"" + q(generalise(it, slots)) + "\"" }
            is AgentText.Cmd.TapName -> (if (cmd.long) "long press" else "tap") + " @\"" + q(generalise(cmd.name, slots)) + "\""
            is AgentText.Cmd.Type -> {
                val text = "\"" + q(generalise(cmd.text, slots)) + "\"" + if (cmd.enter) " enter" else ""
                val field = cmd.id?.let { label(it) }
                if (field != null && cmd.text.isNotBlank() && !field.equals(cmd.text, true)) "type @\"${q(generalise(field, slots))}\" $text" else "type $text"
            }
            is AgentText.Cmd.TypeName -> "type @\"${q(generalise(cmd.name, slots))}\" \"${q(generalise(cmd.text, slots))}\"" + if (cmd.enter) " enter" else ""
            is AgentText.Cmd.Open -> "open ${cmd.app}"
            is AgentText.Cmd.Key -> cmd.key
            is AgentText.Cmd.Scroll -> "scroll ${cmd.direction}"
            else -> null
        }
    }

    /** A remembered step made concrete for this task's card. */
    fun fill(step: String, slots: Map<String, String>): String =
        slots.entries.fold(step) { acc, (k, v) -> acc.replace(k, q(v)) }

    /**
     * The judgment (the "subconscious"): a path is trusted when it has worked and rarely failed. A path from the shared
     * library needs a clean record (worked, never failed) or at least 80% success over 2+ uses.
     */
    fun trusted(ok: Int, fail: Int): Boolean = (ok >= 1 && fail == 0) || (ok >= 2 && ok * 5 >= (ok + fail) * 4)

    /** Only paths whose every text slot is filled by this card can run (no stale message typed by mistake). */
    fun fits(steps: List<String>, slots: Map<String, String>): Boolean =
        steps.all { s -> Regex("\\{(?:text|search|target)\\d+\\}").findAll(s).all { it.value in slots } }
}
