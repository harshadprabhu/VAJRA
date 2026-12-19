package com.vajra.agent

import org.json.JSONObject

/**
 * The Conductor's judgement, with no Android in it (unit-tested):
 * which connected AI does which job, learned from how each one actually performs.
 */
object ConductorText {

    /**
     * How one AI has done: successes, failures, its typical whole-reply time, and its time to the first
     * useful line (what matters when each line runs as it arrives) as a smoothed mean and variance.
     */
    data class Record(val ok: Int = 0, val fail: Int = 0, val avgMs: Double = 0.0, val firstMs: Double = 0.0, val firstVar: Double = 0.0) {
        fun add(success: Boolean, ms: Long) = copy(
            ok = ok + if (success) 1 else 0, fail = fail + if (success) 0 else 1,
            avgMs = if (avgMs == 0.0) ms.toDouble() else avgMs * 0.7 + ms * 0.3,
        )
        /** Exponentially weighted mean and variance (alpha 0.3) of time to the first line. */
        fun addFirst(ms: Long): Record {
            if (firstMs == 0.0) return copy(firstMs = ms.toDouble(), firstVar = (ms * 0.3) * (ms * 0.3))
            val d = ms - firstMs
            return copy(firstMs = firstMs + 0.3 * d, firstVar = 0.7 * (firstVar + 0.3 * d * d))
        }
    }

    /** One connected AI, as the Conductor sees it. [priorMs]: its typical first-line time before any is measured. */
    data class Candidate(val id: String, val quality: Int, val vision: Boolean, val record: Record, val appRecord: Record?,
                         val priorMs: Int = 1500, val main: Boolean = false)

    enum class Job { ACT, QUICK, CHECK }

    /**
     * Expected accuracy: the AI's own track record, starting from its reputation ([quality]) until it has
     * one. Its record on THIS app counts more, once there is enough of it.
     */
    fun accuracy(c: Candidate): Double {
        val prior = c.quality / 100.0
        fun rate(r: Record) = (r.ok + 3 * prior) / (r.ok + r.fail + 3)
        val overall = rate(c.record)
        val app = c.appRecord?.takeIf { it.ok + it.fail >= 2 }?.let { rate(it) } ?: return overall
        return overall * 0.4 + app * 0.6
    }

    /**
     * Expected time to the first useful line: the learned mean plus half a standard deviation (a slow
     * tail costs more than a fast one saves), else the whole-reply time, else the AI's typical speed.
     */
    fun expectedMs(c: Candidate): Double = when {
        c.record.firstMs > 0 -> c.record.firstMs + 0.5 * Math.sqrt(c.record.firstVar)
        c.record.avgMs > 0 -> c.record.avgMs
        else -> c.priorMs.toDouble()
    }

    /**
     * With one AI only, when to also ask its lighter model (it was a fixed 6 s). Nothing measured yet: 6 s. If the strong
     * model usually needs more than 5 s for its first line (Gemini Flash on a free key), the lighter model wins the race
     * anyway, so it starts after 2.5 s instead of 6. Otherwise at the strong model's usual 90th percentile, 2.5 to 6 s.
     */
    fun selfFastDelayMs(c: Candidate): Long {
        val r = c.record
        if (r.firstMs <= 0) return 6000
        if (r.firstMs > 5000) return 2500
        return (r.firstMs + 1.28 * Math.sqrt(r.firstVar)).toLong().coerceIn(2500, 6000)
    }

    /** The 90th-percentile first-line time: when to stop waiting and ask a second AI too. */
    fun hedgeDelayMs(c: Candidate): Long {
        val p90 = if (c.record.firstMs > 0) c.record.firstMs + 1.28 * Math.sqrt(c.record.firstVar) else c.priorMs * 1.6
        return p90.toLong().coerceIn(900, 4000)
    }

    /**
     * The one number that decides: expected seconds per USEFUL step. A step that's wrong has to be
     * done again, so an AI right a of the time needs 1/a tries on average (geometric): cost = T / a.
     * Quick answers aren't redone when slightly off, so accuracy counts less there (sqrt a).
     * Your main AI is trusted more (x0.7) until its record says otherwise.
     */
    fun cost(c: Candidate, job: Job): Double {
        val a = accuracy(c).coerceIn(0.05, 1.0)
        val base = expectedMs(c) / if (job == Job.QUICK) Math.sqrt(a) else a
        return if (c.main) base * 0.7 else base
    }

    /** Best first (lowest cost). Seeing the screen needs an AI that can look at pictures. */
    fun rank(cands: List<Candidate>, job: Job, needVision: Boolean = false): List<String> =
        cands.filter { !needVision || it.vision }.ifEmpty { cands }
            .sortedBy { cost(it, job) }.map { it.id }

    /**
     * Requests-per-minute budget for one AI, learned AIMD-style (like TCP): +1 per minute allowed after
     * each success, halved and a 15 s pause after a "too many requests". Keeps Vajra under free-tier
     * limits so the AI is never busy when it matters. [reserve]: calls kept free for the main task.
     */
    class Budget(var perMin: Double = 30.0) {
        private val calls = ArrayDeque<Long>()
        var pausedUntil = 0L
            private set
        @Synchronized fun canUse(now: Long, reserve: Int = 0): Boolean {
            while (calls.isNotEmpty() && now - calls.first() > 60_000) calls.removeFirst()
            return now >= pausedUntil && calls.size + reserve < perMin
        }
        @Synchronized fun used(now: Long) { calls.addLast(now) }
        @Synchronized fun ok() { perMin = minOf(120.0, perMin + 1) }
        @Synchronized fun tooMany(now: Long) { perMin = maxOf(2.0, perMin / 2); pausedUntil = now + 15_000 }
    }

    /** The roles for one task: who works, who double-checks, who answers quick things. */
    data class Roles(val actor: String?, val checker: String?, val quick: String?)

    /**
     * Does this refusal mean "you've used today's free allowance" (not just "slow down for a minute")?
     * OpenRouter: free-models-per-day; Gemini: ...PerDay quota; Groq: requests per day (RPD); generic "daily".
     */
    fun dailyLimit(message: String?): Boolean =
        Regex("per[ _-]?day|PerDay|daily|\\bRPD\\b|free-models-per-day|quota.*(exhaust|exceed)|exceeded your current quota",
            RegexOption.IGNORE_CASE).containsMatchIn(message.orEmpty())

    /** When a used-up daily allowance comes back: the next midnight UTC (Gemini's Pacific midnight is ~8 h later: +9 h covers both). */
    fun allowanceBack(now: Long, provider: String): Long {
        val day = 86_400_000L
        val nextUtc = (now / day + 1) * day
        return if (provider == "gemini") nextUtc + 9 * 3_600_000L else nextUtc + 60_000L
    }

    /**
     * The relay of free AIs: who does a job when team mode is off. Your chosen AI while it has allowance; when it is
     * used up for today (or busy this minute), the next switched-on AI takes over, best first. Pure.
     */
    fun relay(first: String?, rankedAllOn: List<String>, outToday: Set<String>, busyNow: Set<String>): List<String> {
        val usable = rankedAllOn.filter { it !in outToday }
        if (first != null && first in usable && first !in busyNow) return listOf(first)
        val fresh = usable.filter { it !in busyNow }
        return (fresh + usable.filter { it in busyNow }).distinct().ifEmpty { listOfNotNull(first) }
    }

    fun roles(cands: List<Candidate>, needVision: Boolean): Roles {
        val act = rank(cands, Job.ACT, needVision)
        val actor = act.firstOrNull()
        val checker = rank(cands, Job.CHECK, needVision).firstOrNull { it != actor }
        val quick = rank(cands, Job.QUICK).firstOrNull()
        return Roles(actor, checker, quick)
    }

    // ---------- scoreboard storage ----------

    fun encode(board: Map<String, Record>): String = JSONObject().apply {
        board.forEach { (k, r) -> put(k, JSONObject().put("ok", r.ok).put("fail", r.fail).put("ms", r.avgMs).put("f", r.firstMs).put("v", r.firstVar)) }
    }.toString()

    fun decode(json: String?): MutableMap<String, Record> {
        val out = HashMap<String, Record>()
        if (json.isNullOrBlank()) return out
        return try {
            val o = JSONObject(json)
            o.keys().forEach { k -> o.optJSONObject(k)?.let { out[k] = Record(it.optInt("ok"), it.optInt("fail"), it.optDouble("ms", 0.0), it.optDouble("f", 0.0), it.optDouble("v", 0.0)) } }
            out
        } catch (_: Exception) { out }
    }

    // ---------- picking models from a provider's list ----------

    private val NOT_CHAT = Regex("embed|whisper|tts|audio|transcri|image|dall|moderation|guard|rerank|vision-preview|realtime|search-preview|instruct-only|code-|-code|ocr", RegexOption.IGNORE_CASE)
    private val FAST = Regex("flash-lite|lite|mini|haiku|small|fast|instant|8b|nano|turbo", RegexOption.IGNORE_CASE)
    private val STRONG = Regex("sonnet|opus|pro|large|medium|max|ultra|latest|reasoning|70b|405b|plus", RegexOption.IGNORE_CASE)

    /**
     * From the model ids a provider offers, pick a strong one (for working screens) and a fast one
     * (for quick jobs). Newer-looking names (higher version numbers) win ties.
     */
    fun pickModels(ids: List<String>): Pair<String, String>? {
        val chat = ids.filter { it.isNotBlank() && !NOT_CHAT.containsMatchIn(it) }.distinct()
        if (chat.isEmpty()) return null
        fun version(id: String) = Regex("(\\d+(?:\\.\\d+)?)").findAll(id).mapNotNull { it.value.toDoubleOrNull() }.filter { it < 100 }.maxOrNull() ?: 0.0
        val strong = chat.filter { STRONG.containsMatchIn(it) && !FAST.containsMatchIn(it) }.maxByOrNull { version(it) }
            ?: chat.filter { !FAST.containsMatchIn(it) }.maxByOrNull { version(it) } ?: chat.first()
        val fast = chat.filter { FAST.containsMatchIn(it) }.maxByOrNull { version(it) } ?: strong
        return strong to fast
    }
}
