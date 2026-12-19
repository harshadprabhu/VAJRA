package com.vajra.agent

/**
 * Acting while you talk (pure, unit-tested in NluCorpus [reactive]).
 *
 * As your words stream in, a part of the sentence is DONE being said once you have moved on to the next part
 * ("set an alarm for 7 and then turn on dark..." -> "set an alarm for 7" is finished). Such a part runs at once, while
 * you keep talking, if Vajra's instant rules fully understand it and it is safe to do without waiting for the rest:
 * alarms, timers, switches, brightness, volume, opening an app or a page, searches, routes, lists, answers.
 * Anything with someone's words or consequences (messages, calls, payments, deleting, contacts, calendar) and anything
 * that needs the AI waits for the end of the sentence, and so does everything after it (order is kept).
 */
object ReactiveText {
    private val SAFE = Regex(
        // (no media keys or volume: a play/pause or a volume beep from half-heard words is exactly the "sound" to avoid)
        "^(?:everyday:(?:alarm|timer|setting|brightness|torch|screen_timeout|font_size|time|date|battery|calc|" +
            "list_add|site_search|web_search|route|navigate|nearby|where_am_i|settings_home|stopwatch|phone_info)|intent:(?:open|url|home|back))\\b"
    )

    /** The parts of what you've said so far that are finished being said (all but the one you're still saying). */
    fun finished(transcript: String): List<String> {
        val t = transcript.trim()
        if (t.isEmpty()) return emptyList()
        val parts = Intents.clauses(Lang.normalise(t))
        if (parts.size < 2) return emptyList()
        // The part you're on must have begun (2+ words), so "...for 7 and" isn't taken as finished: "7 and 30" may follow.
        if (parts.last().trim().split(Regex("\\s+")).size < 2) return parts.dropLast(2)
        return parts.dropLast(1)
    }

    /**
     * The finished parts that may run now, after the first [done] already ran: the next safe ones in order, stopping at
     * the first that must wait for the whole sentence.
     */
    fun runnable(transcript: String, done: Int): List<String> {
        val fin = finished(transcript)
        val out = ArrayList<String>()
        for (p in fin.drop(done)) {
            val plan = Router.plan(p)
            if (plan.size != 1 || !SAFE.containsMatchIn(plan[0])) break
            out.add(p)
        }
        return out
    }

    private fun words(s: String) = Lang.normalise(s).lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }

    /** Two transcripts of the same sentence (the later one may be longer or corrected at the end): the first 3 words match. */
    fun sameSentence(a: String, b: String): Boolean {
        val x = words(a); val y = words(b)
        val n = minOf(3, x.size, y.size)
        return n > 0 && x.take(n) == y.take(n)
    }

    /** What is left to do after the first [done] parts ran while you were talking ("" if nothing). */
    fun remaining(transcript: String, done: Int): String =
        Intents.clauses(Lang.normalise(transcript.trim())).drop(done).joinToString(" and ")
}
