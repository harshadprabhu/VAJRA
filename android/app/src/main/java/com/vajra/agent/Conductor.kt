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
    fun connected(): List<String> {
        if (prefs.mode == Prefs.MODE_LOCAL_ONLY) return emptyList()
        if (!prefs.swarm) return listOf(prefs.provider).filter { prefs.readyFor(it) }
        val picked = prefs.swarmMembers
        return Providers.ALL.filter { prefs.readyFor(it) && it in picked }
            .ifEmpty { listOf(prefs.provider).filter { prefs.readyFor(it) } }
    }

    private fun candidates(app: String): List<ConductorText.Candidate> {
        val board = synchronized(LOCK) { ConductorText.decode(prefs.scoreboard) }
        return connected().map { p ->
            val i = Providers.info(p)
            ConductorText.Candidate(p, i.quality, i.vision || p == Providers.CUSTOM,
                board[p] ?: ConductorText.Record(), board["$p@$app"])
        }
    }

    /** Who should do [job] on [app], best first. Your main AI wins ties while nothing is known yet. */
    fun order(job: ConductorText.Job, app: String, needVision: Boolean = false): List<String> {
        val ranked = ConductorText.rank(candidates(app), job, needVision)
        return if (prefs.swarm) ranked else listOf(prefs.provider).filter { it in ranked }
    }

    fun roles(app: String, needVision: Boolean) = ConductorText.roles(candidates(app), needVision)

    /** Perplexity answers questions about now (news, prices, scores) when you've connected it. */
    fun webAI(): String? = Providers.PERPLEXITY.takeIf { it in connected() }

    /** Learns from every result: who succeeded, and how fast, overall and on this app. */
    fun record(p: String, app: String, success: Boolean, ms: Long) = synchronized(LOCK) {
        val board = ConductorText.decode(prefs.scoreboard)
        board[p] = (board[p] ?: ConductorText.Record()).add(success, ms)
        if (app.isNotBlank()) board["$p@$app"] = (board["$p@$app"] ?: ConductorText.Record()).add(success, ms)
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
                return block(p).also { record(p, app, true, System.currentTimeMillis() - t0) }
            } catch (e: LlmClient.AiError) {
                record(p, app, false, System.currentTimeMillis() - t0)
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

        /**
         * Asks a provider which models it offers and picks a strong one and a fast one automatically,
         * so nobody has to know model names. Returns a short note, or null if the list couldn't be read.
         */
        fun autoPickModels(prefs: Prefs, p: String): String? {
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
