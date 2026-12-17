package com.vajra.agent

import org.json.JSONObject

/**
 * The Conductor's judgement, with no Android in it (unit-tested):
 * which connected AI does which job, learned from how each one actually performs.
 */
object ConductorText {

    /** How one AI has done: successes, failures and its typical reply time (smoothed). */
    data class Record(val ok: Int = 0, val fail: Int = 0, val avgMs: Double = 0.0) {
        fun add(success: Boolean, ms: Long) = Record(
            ok + if (success) 1 else 0, fail + if (success) 0 else 1,
            if (avgMs == 0.0) ms.toDouble() else avgMs * 0.7 + ms * 0.3,
        )
    }

    /** One connected AI, as the Conductor sees it. */
    data class Candidate(val id: String, val quality: Int, val vision: Boolean, val record: Record, val appRecord: Record?)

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

    /** 1.0 for instant, 0.5 at 3 seconds, lower as it gets slower. Unknown speed counts as average. */
    fun speed(c: Candidate): Double = if (c.record.avgMs <= 0) 0.5 else 1.0 / (1.0 + c.record.avgMs / 3000.0)

    /** Working the screen needs accuracy most; quick answers and checks need speed most. */
    fun score(c: Candidate, job: Job): Double = when (job) {
        Job.ACT -> accuracy(c) * 0.8 + speed(c) * 0.2
        Job.CHECK -> accuracy(c) * 0.6 + speed(c) * 0.4
        Job.QUICK -> accuracy(c) * 0.4 + speed(c) * 0.6
    }

    /** Best first. Seeing the screen needs an AI that can look at pictures. */
    fun rank(cands: List<Candidate>, job: Job, needVision: Boolean = false): List<String> =
        cands.filter { !needVision || it.vision }.ifEmpty { cands }
            .sortedByDescending { score(it, job) }.map { it.id }

    /** The roles for one task: who works, who double-checks, who answers quick things. */
    data class Roles(val actor: String?, val checker: String?, val quick: String?)

    fun roles(cands: List<Candidate>, needVision: Boolean): Roles {
        val act = rank(cands, Job.ACT, needVision)
        val actor = act.firstOrNull()
        val checker = rank(cands, Job.CHECK, needVision).firstOrNull { it != actor }
        val quick = rank(cands, Job.QUICK).firstOrNull()
        return Roles(actor, checker, quick)
    }

    // ---------- scoreboard storage ----------

    fun encode(board: Map<String, Record>): String = JSONObject().apply {
        board.forEach { (k, r) -> put(k, JSONObject().put("ok", r.ok).put("fail", r.fail).put("ms", r.avgMs)) }
    }.toString()

    fun decode(json: String?): MutableMap<String, Record> {
        val out = HashMap<String, Record>()
        if (json.isNullOrBlank()) return out
        return try {
            val o = JSONObject(json)
            o.keys().forEach { k -> o.optJSONObject(k)?.let { out[k] = Record(it.optInt("ok"), it.optInt("fail"), it.optDouble("ms", 0.0)) } }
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
