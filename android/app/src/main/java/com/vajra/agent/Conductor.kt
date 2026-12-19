package com.vajra.agent

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The Conductor: the judge over every AI you've connected. For each job it picks who does it,
 * from what it has learned about each AI (accuracy and speed, overall and on this app):
 *  - the ACTOR works the screen (the most accurate one that can see),
 *  - the CHECKER double-checks "done" claims and takes over when the actor gets stuck,
 *  - the QUICK one answers simple questions and yes/no checks (the fastest good one),
 *  - Perplexity, when connected, answers questions about what's happening now, with web sources.
 * If an AI is busy, out of limit or refuses the key, the next one takes over without you noticing.
 * With team mode off, only your chosen AI is used.
 */
class Conductor(private val context: Context, private val prefs: Prefs) {

    /** The AIs that can take part right now. */
    /**
     * The AIs Vajra may use: only switched-on ones. Team mode on: all of them. Off: just the ones you gave a
     * job to, plus your main AI.
     */
    fun connected(): List<String> {
        if (prefs.mode == Prefs.MODE_LOCAL_ONLY) return emptyList()
        val on = Providers.ALL.filter { prefs.usable(it) }
        if (prefs.swarm) return on
        val chosen = (listOf("act", "quick", "web").map { prefs.roleFor(it) } + prefs.provider).filter { it in on }.distinct()
        return chosen.ifEmpty { on.take(1) }
    }

    private fun pinned(job: ConductorText.Job): String? =
        prefs.roleFor(if (job == ConductorText.Job.QUICK) "quick" else "act").takeIf { it != "auto" && it != "off" && prefs.usable(it) }

    /** AIs whose free allowance for today is used up. */
    fun outToday(now: Long = System.currentTimeMillis()): Set<String> = Providers.ALL.filter { prefs.outUntil(it) > now }.toSet()

    private fun candidates(app: String, all: Boolean = false): List<ConductorText.Candidate> {
        val board = synchronized(LOCK) { ConductorText.decode(prefs.scoreboard) }
        val pool = if (all && prefs.mode != Prefs.MODE_LOCAL_ONLY) Providers.ALL.filter { prefs.usable(it) } else connected()
        return pool.map { p ->
            val i = Providers.info(p)
            ConductorText.Candidate(p, i.quality, i.vision || p == Providers.CUSTOM,
                board[p] ?: ConductorText.Record(), board["$p@$app"], i.priorMs, main = p == prefs.provider)
        }
    }

    /** Who should do [job] on [app], best first. Your main AI wins ties while nothing is known yet. */
    fun order(job: ConductorText.Job, app: String, needVision: Boolean = false): List<String> {
        val ranked = ConductorText.rank(candidates(app), job, needVision)
        // The AI you chose for this job goes first; without a choice, team off means your main AI.
        val first = pinned(job) ?: if (prefs.swarm) null else prefs.provider.takeIf { it in ranked }
        val now = System.currentTimeMillis()
        val out = outToday(now)
        val list = when {
            first == null -> ranked
            prefs.swarm -> listOf(first) + (ranked - first)
            job == ConductorText.Job.ACT -> {
                // Team off: one AI at a time, but a relay. When yours has used today's free allowance (or is busy this
                // minute), the next AI you switched on takes over, so free keys add up instead of stopping you.
                val allOn = ConductorText.rank(candidates(app, all = true), job, needVision)
                ConductorText.relay(first, allOn, out, allOn.filter { !budget(it).canUse(now) }.toSet())
            }
            else -> {
                val rest = ranked.filter { it != first && it in connected() }
                // Your AI used up for today: any other switched-on AI answers instead (not nobody).
                if (first in out) ConductorText.relay(first, ConductorText.rank(candidates(app, all = true), job, needVision), out, emptySet()) + rest
                else listOf(first) + rest
            }
        }.distinct().filter { it in ranked || it == first || job == ConductorText.Job.ACT || first in out }.filter { it !in out || list1(out, it) }
        // An AI that's out of its per-minute budget goes last (it would only answer "busy").
        return list.sortedBy { if (budget(it).canUse(now)) 0 else 1 }
    }

    /** Keep a used-up AI only when it is the sole one left (better a polite refusal than no AI at all). */
    private fun list1(out: Set<String>, p: String) = Providers.ALL.count { prefs.usable(it) && it !in out } == 0

    /**
     * For background jobs (getting ready while you talk, checks): an AI with spare budget that ISN'T the
     * one doing the main work, so the two never queue behind each other or share a rate limit.
     */
    fun spare(app: String): String? {
        val now = System.currentTimeMillis()
        val main = order(ConductorText.Job.ACT, app).firstOrNull()
        val quick = order(ConductorText.Job.QUICK, app).filter { budget(it).canUse(now, reserve = 3) }
        return quick.firstOrNull { it != main } ?: quick.firstOrNull()?.takeIf { connected().size == 1 }
    }

    /**
     * Streams one reply the fastest way the maths allows ("hedged request", as Google does for search):
     * ask the best AI; if its first line hasn't come by its usual 90th-percentile time, ask the next one too,
     * and keep whichever finishes a line first (the other is cancelled). If the first one fails outright,
     * the next one starts at once. Costs about 10% extra calls; cuts the slow tail sharply.
     * Returns the winner's id. Throws the last AiError only if every AI failed.
     */
    fun hedged(
        order: List<String>, app: String, system: String, user: String, image: String?, maxTokens: Int,
        fast: Boolean, outer: LlmClient.Cancel? = null, log: (String) -> Unit = {}, onText: (String) -> Unit,
    ): String {
        val ranked = order.take(2)
        if (ranked.isEmpty()) throw LlmClient.AiError("No AI is connected. Add one in Vajra's settings.", 0, false)
        val cands = candidates(app).associateBy { it.id }
        val t0 = System.currentTimeMillis()
        val race = SwarmText.Race(onText = onText)
        val cancels = HashMap<String, LlmClient.Cancel>()
        val errors = java.util.concurrent.ConcurrentHashMap<String, LlmClient.AiError>()
        val lock = Object()
        val running = HashSet<String>()
        var firstAt = 0L
        // p may be "<provider>#fast": the same AI's lighter model, racing as a backup.
        fun start(p: String) {
            val c = LlmClient.Cancel(); cancels[p] = c; running.add(p)
            val prov = p.substringBefore('#'); val useFast = fast || p.endsWith("#fast")
            budget(prov).used(System.currentTimeMillis())
            Thread {
                try {
                    LlmClient(prefs).stream(system, user, image, maxTokens, provider = prov, cancel = c, fast = useFast,
                        retry = ranked.size == 1) { piece ->
                        if (!race.feed(p, piece)) c.cancel()
                        else if (race.winner == p && firstAt == 0L) { firstAt = System.currentTimeMillis(); synchronized(lock) { lock.notifyAll() } }
                    }
                    race.finished(p)
                    // The lighter model's times are kept apart ("gemini#fast"), so they don't make the strong model look fast.
                    if (race.winner == p) { budget(prov).ok(); record(p, app, true, System.currentTimeMillis() - t0, if (firstAt > 0) firstAt - t0 else null) }
                } catch (e: LlmClient.AiError) {
                    if (!c.cancelled) {
                        errors[p] = e
                        if (e.code == 429) budget(prov).tooMany(System.currentTimeMillis())
                        // Today's free allowance is gone: rest this AI until it comes back; the relay moves on.
                        if ((e.code == 429 || e.code == 403 || e.code == 402) && ConductorText.dailyLimit(e.message)) {
                            val back = ConductorText.allowanceBack(System.currentTimeMillis(), prov)
                            prefs.setOutUntil(prov, back)
                            log("Conductor: ${Providers.info(prov).name} has used today's free allowance; the next AI takes over")
                        }
                        record(prov, app, false, System.currentTimeMillis() - t0)
                    }
                } catch (e: Exception) {
                    if (!c.cancelled) errors[p] = LlmClient.AiError(e.message ?: "AI error", 0, true)
                } finally {
                    synchronized(lock) { running.remove(p); lock.notifyAll() }
                }
            }.apply { name = "hedge-$p" }.start()
        }
        val primary = ranked[0]
        // With one AI only, its lighter model is the backup (Gemini Flash-Lite runs on separate capacity): a reply that
        // hasn't started in 6 s no longer stalls the task for 25 s.
        val selfFast = if (!fast && ranked.size == 1 && prefs.fastModelFor(primary).let { it.isNotBlank() && it != prefs.modelFor(primary) }) "$primary#fast" else null
        val backup = ranked.getOrNull(1)?.takeIf { budget(it).canUse(System.currentTimeMillis(), reserve = 1) } ?: selfFast
        val delay = if (backup == selfFast && selfFast != null) cands[primary]?.let { ConductorText.selfFastDelayMs(it) } ?: 6000L
            else cands[primary]?.let { ConductorText.hedgeDelayMs(it) } ?: 2500L
        synchronized(lock) {
            start(primary)
            var hedgedYet = false
            while (true) {
                if (outer?.cancelled == true) { cancels.values.forEach { it.cancel() }; break }
                val w = race.winner
                if (w != null && w !in running) break               // the winner has finished streaming
                if (w == null && running.isEmpty() && (hedgedYet || backup == null)) break // everyone failed
                val now = System.currentTimeMillis()
                if (!hedgedYet && backup != null && w == null && (now - t0 >= delay || errors.containsKey(primary))) {
                    hedgedYet = true
                    val bName = Providers.info(backup.substringBefore('#')).name + if (backup.endsWith("#fast")) " (lighter model)" else ""
                    log(if (errors.containsKey(primary)) "Conductor: ${Providers.info(primary).name} failed; $bName takes over"
                        else "Conductor: ${Providers.info(primary).name} slow (${now - t0} ms); asking $bName too")
                    start(backup)
                    continue
                }
                lock.wait(if (!hedgedYet && backup != null && w == null) maxOf(1L, delay - (now - t0)).coerceAtMost(200) else 200)
            }
        }
        val w = race.winner
        cancels.filterKeys { it != w }.values.forEach { it.cancel() }
        if (w == null) {
            if (outer?.cancelled == true) throw RuntimeException("cancelled")
            throw errors.values.lastOrNull() ?: LlmClient.AiError("No AI answered.", 0, true)
        }
        // The strong model lost to its own lighter model: it had no first line yet, so at least this long counts as its time
        // (otherwise only its fast replies were ever measured and the wait above would learn too little).
        if (w == selfFast && selfFast != null) recordFirst(primary, System.currentTimeMillis() - t0)
        if (w != primary) log("Conductor: ${Providers.info(w.substringBefore('#')).name}${if (w.endsWith("#fast")) " (lighter model)" else ""} answered first (${System.currentTimeMillis() - t0} ms)")
        return w.substringBefore('#')
    }

    fun roles(app: String, needVision: Boolean) = ConductorText.roles(candidates(app), needVision)

    /** Perplexity answers questions about now (news, prices, scores) when you've connected it. */
    fun webAI(): String? = when (val r = prefs.roleFor("web")) {
        "off" -> null
        "auto" -> Providers.PERPLEXITY.takeIf { prefs.usable(it) }
        else -> r.takeIf { prefs.usable(it) }
    }

    /** Learns from every result: who succeeded, and how fast, overall and on this app. */
    /** Only a first-line time (no success or failure counted). */
    fun recordFirst(p: String, firstMs: Long) = synchronized(LOCK) {
        val board = ConductorText.decode(prefs.scoreboard)
        board[p] = (board[p] ?: ConductorText.Record()).addFirst(firstMs)
        prefs.scoreboard = ConductorText.encode(board)
    }

    fun record(p: String, app: String, success: Boolean, ms: Long, firstMs: Long? = null) = synchronized(LOCK) {
        val board = ConductorText.decode(prefs.scoreboard)
        fun upd(r: ConductorText.Record?) = (r ?: ConductorText.Record()).add(success, ms).let { if (firstMs != null) it.addFirst(firstMs) else it }
        board[p] = upd(board[p])
        if (app.isNotBlank()) board["$p@$app"] = upd(board["$p@$app"])
        // Keep it small: the 150 most used entries.
        val trimmed = board.entries.sortedByDescending { it.value.ok + it.value.fail }.take(150).associate { it.key to it.value }
        prefs.scoreboard = ConductorText.encode(trimmed)
    }

    /**
     * Runs [block] with the best AI for the job; if that AI is busy, out of limit or refuses the key,
     * the next one takes over. Throws the last error only if every one failed.
     */
    fun <T> withFallback(order: List<String>, app: String, log: (String) -> Unit, block: (String) -> T): T {
        var last: Exception? = null
        for (p in order) {
            val t0 = System.currentTimeMillis()
            try {
                budget(p).used(t0)
                return block(p).also { record(p, app, true, System.currentTimeMillis() - t0); budget(p).ok() }
            } catch (e: LlmClient.AiError) {
                record(p, app, false, System.currentTimeMillis() - t0)
                if (e.code == 429) budget(p).tooMany(System.currentTimeMillis())
                log("Conductor: ${Providers.info(p).name} couldn't (${e.message?.take(60)}); next AI")
                last = e
            }
        }
        throw last ?: LlmClient.AiError("No AI is connected. Add one in Vajra's settings.", 0, false)
    }

    /** Plain-words summary of who does what, for the settings screen. */
    fun describe(): String {
        val c = connected()
        if (c.isEmpty()) return "No AI connected yet."
        if (c.size == 1) return "${Providers.info(c[0]).name} does everything."
        val r = roles("", needVision = prefs.cloudCanSee)
        return buildList {
            r.actor?.let { add("Works the screen: ${Providers.info(it).name}") }
            r.checker?.let { add("Double-checks: ${Providers.info(it).name}") }
            r.quick?.let { add("Quick answers: ${Providers.info(it).name}") }
            webAI()?.let { add("Web answers: ${Providers.info(it).name}") }
        }.joinToString("\n")
    }

    companion object {
        private val LOCK = Any()
        private val budgets = java.util.concurrent.ConcurrentHashMap<String, ConductorText.Budget>()
        /** Gemini's free tier allows about 10 a minute; others start at 30 and learn. */
        fun budget(p: String): ConductorText.Budget = budgets.getOrPut(p) { ConductorText.Budget(when (p) { Providers.GEMINI -> 10.0; Providers.OPENROUTER -> 18.0; else -> 30.0 }) }

        /**
         * Asks a provider which models it offers and picks a strong one and a fast one automatically,
         * so nobody has to know model names. Returns a short note, or null if the list couldn't be read.
         */
        /**
         * OpenRouter's model list changes every week. Checks (public list, no key needed) that the chosen models still
         * exist and can see pictures; replaces any that don't with the first good one from Providers.OPENROUTER_PREFERRED.
         */
        fun openRouterModels(prefs: Prefs): String? = try {
            val conn = URL("https://openrouter.ai/api/v1/models").openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000; conn.readTimeout = 20_000
            val text = conn.inputStream.bufferedReader().use { it.readText() }; conn.disconnect()
            val arr = JSONObject(text).optJSONArray("data")
            val seeing = HashSet<String>()
            if (arr != null) for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val inputs = m.optJSONObject("architecture")?.optJSONArray("input_modalities")?.toString().orEmpty()
                if ("image" in inputs) seeing.add(m.optString("id"))
            }
            val p = Providers.OPENROUTER
            seeing.add(Providers.OPENROUTER_FREE_FAST) // the free router takes pictures; it isn't listed as one model
            // An account that never bought credit gets free models only: pick those instead of paid ones.
            val free = try {
                val k = URL("https://openrouter.ai/api/v1/key").openConnection() as HttpURLConnection
                k.connectTimeout = 10_000; k.readTimeout = 15_000
                k.setRequestProperty("Authorization", "Bearer ${prefs.keyFor(p)}")
                val d = JSONObject(k.inputStream.bufferedReader().use { it.readText() }).optJSONObject("data")
                k.disconnect()
                d?.optBoolean("is_free_tier", false) == true
            } catch (_: Exception) { false }
            val list = if (free) Providers.OPENROUTER_FREE_PREFERRED else Providers.OPENROUTER_PREFERRED
            fun ok(m: String) = m in seeing && (!free || m.endsWith(":free") || m == Providers.OPENROUTER_FREE_FAST)
            fun pick(now: String, avoid: String?) = if (ok(now)) now else list.firstOrNull { ok(it) && it != avoid } ?: now
            val strong = pick(prefs.modelFor(p), null)
            val fast = pick(prefs.fastModelFor(p), strong)
            if (strong != prefs.modelFor(p)) prefs.setModelFor(p, strong)
            if (fast != prefs.fastModelFor(p)) prefs.setFastModelFor(p, fast)
            "OpenRouter: using $strong (backup: $fast)" + (if (free) ", free models: 50 requests a day." else ".")
        } catch (e: Exception) { null }

        fun autoPickModels(prefs: Prefs, p: String): String? {
            if (p == Providers.OPENROUTER) return openRouterModels(prefs)
            // Gemini and Claude keep their tuned defaults (fast enough, on free tiers where they exist).
            if (p in setOf(Providers.FREE, Providers.CHATGPT, Providers.OPENROUTER, Providers.PERPLEXITY, Providers.GEMINI, Providers.CLAUDE)) return null
            val base = Providers.baseUrl(p, prefs).trimEnd('/')
            if (base.isBlank() || prefs.keyFor(p).isBlank()) return null
            return try {
                val conn = URL("$base/models").openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000; conn.readTimeout = 15_000
                if (p == Providers.CLAUDE) { conn.setRequestProperty("x-api-key", prefs.keyFor(p)); conn.setRequestProperty("anthropic-version", "2023-06-01") }
                else conn.setRequestProperty("Authorization", "Bearer ${prefs.keyFor(p)}")
                val ok = conn.responseCode in 200..299
                val text = (if (ok) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()
                if (!ok) return "That key was refused (${conn.responseCode}). Check it and save again."
                val arr = JSONObject(text).optJSONArray("data") ?: JSONObject(text).optJSONArray("models") ?: return null
                val ids = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id")?.removePrefix("models/")?.ifBlank { null } }
                val (strong, fast) = ConductorText.pickModels(ids) ?: return null
                // Keep a model the person typed themselves; fill in only what's missing or default.
                if (prefs.modelFor(p).isBlank() || prefs.modelFor(p) == Providers.defaultModel(p)) prefs.setModelFor(p, strong)
                prefs.setFastModelFor(p, fast)
                "Using ${prefs.modelFor(p)} (quick jobs: $fast)."
            } catch (e: Exception) { null }
        }
    }
}
