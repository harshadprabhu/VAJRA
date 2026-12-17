package com.vajra.agent

/** Turns the log into a short "Recent" list: each command with its result, ✓ or ✕ (pure, tested). */
object RecentText {
    data class Entry(val command: String, val result: String, val ms: Long?, val ok: Boolean?)

    private val FAIL = Regex(
        "^(?:failed|couldn't|could not|i couldn't|i can't|i don't|i didn't|stopped|cancelled|no ai|ai error|" +
            "the ai at|too many requests|didn't understand|sorry|error|turn on|download the|choose an ai)",
        RegexOption.IGNORE_CASE,
    )

    fun ok(result: String): Boolean = !FAIL.containsMatchIn(result.trim())

    /** Newest first. A command still running has no result yet (ok = null). */
    fun parse(lines: List<String>, max: Int = 8): List<Entry> {
        val out = ArrayList<Entry>()
        var current: String? = null
        for (line in lines) {
            when {
                line.startsWith("Command: ") -> {
                    current?.let { out.add(Entry(it, "", null, null)) }
                    current = line.removePrefix("Command: ").substringBefore("   (heard:").trim()
                }
                line.startsWith("Result: ") && current != null -> {
                    val body = line.removePrefix("Result: ")
                    val m = Regex("\\s+\\((\\d+) ms\\)$").find(body)
                    val result = (if (m != null) body.substring(0, m.range.first) else body).trim()
                    out.add(Entry(current!!, result, m?.groupValues?.get(1)?.toLongOrNull(), ok(result)))
                    current = null
                }
            }
        }
        current?.let { out.add(Entry(it, "", null, null)) }
        return out.asReversed().take(max)
    }

    fun time(ms: Long?): String = when {
        ms == null -> ""
        ms < 1000 -> "$ms ms"
        else -> String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)
    }
}
