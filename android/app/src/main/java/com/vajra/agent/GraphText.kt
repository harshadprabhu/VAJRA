package com.vajra.agent

import java.net.URLEncoder

/**
 * Splitting a chained command into jobs that run at the same time (pure, unit-tested).
 *
 * "Find the best route from my place to Dapoli, send it to Madhura and tell her the plan is on 8 October"
 * becomes:   A = route here -> Dapoli          (no screen needed: it's a Maps link)
 *            B = contact Madhura               (no screen needed: the contacts list)
 *            C = write ... {A}                 (an AI writes the message)
 *            D = send whatsapp B C             (the only step that needs the screen)
 * A, B and C don't depend on each other, so they run together; D waits for all three. The time is the
 * longest chain (the "span"), not the sum: about max(A, B, C) + D.
 */
object GraphText {
    const val PROMPT = "Split the user's phone command into jobs that can run at the same time. One job per line: ID = op args. IDs are A, B, C...\n" +
        "Ops:\n" +
        "route <from> -> <to>   a Google Maps directions link (from: here, for the user's own location)\n" +
        "place <query>   a Google Maps link to a place\n" +
        "search <query>   a web search link\n" +
        "link <https address>   any web page or web app the user means (a site's own address, a search or product page)\n" +
        "info <question>   a fact or answer the message or a later job needs, looked up by an AI\n" +
        "contact <name>   a person in the user's contacts\n" +
        "write <instructions>   message text written for the user; put other jobs' results in with {ID}\n" +
        "show <ID>   open a route, place, search or link job's page on the screen\n" +
        "send <app> <contact ID> <write ID>   send in any messaging app: whatsapp, sms, telegram, instagram, gmail, slack...\n" +
        "do <task>   anything done by working an app or web page step by step, in ANY app (installed or to install from the Play Store); " +
        "name the app in the task and put other jobs' results in with {ID}\n" +
        "Rules: as few jobs as possible. Keep the user's exact facts (dates, times, names, places) in write instructions. " +
        "If a link belongs in the message, the write instruction must contain {ID} and say to include it. " +
        "Say which language if the user asked for one. Default to whatsapp for messages. " +
        "If the command is one simple step, or nothing here fits, reply with just: none"

    data class Node(val id: String, val op: String, val args: String, val deps: List<String>)

    private val OPS = setOf("route", "place", "search", "link", "info", "contact", "write", "show", "send", "do", "agent")
    /** Jobs that use the screen: only one at a time (there is one screen). */
    val SCREEN = setOf("show", "send", "do", "agent")
    private val LINKS = setOf("route", "place", "search", "link")

    /** The AI's plan, checked: known jobs, existing references, no loops, a send has a person and a text. Null if unusable. */
    fun parse(reply: String): List<Node>? {
        val nodes = ArrayList<Node>()
        for (raw in reply.lines()) {
            val line = raw.trim().trim('`', '*', '-', ' ')
            if (line.isEmpty()) continue
            if (line.equals("none", true)) return null
            val m = Regex("^([A-Z])\\s*=\\s*([a-z]+)\\s*(.*)$").matchEntire(line) ?: continue
            val (id, op0, args) = m.destructured
            val op = if (op0 == "agent") "do" else op0
            if (op !in OPS || nodes.any { it.id == id }) return null
            val refs = Regex("\\{([A-Z])\\}").findAll(args).map { it.groupValues[1] }.toMutableList()
            when (op) {
                "send" -> {
                    val p = args.trim().split(Regex("\\s+"))
                    // <app, maybe several words> <contact ID> <text ID>
                    if (p.size < 3 || !p[p.size - 2].matches(Regex("[A-Z]")) || !p.last().matches(Regex("[A-Z]"))) return null
                    refs += listOf(p[p.size - 2], p.last())
                }
                "link" -> if (!PrepText.safeUrl(args.trim())) return null
                "show" -> { val r = args.trim().trim('{', '}'); if (!r.matches(Regex("[A-Z]"))) return null; refs += r }
                "route" -> if (!args.contains("->")) return null
            }
            nodes.add(Node(id, op, args.trim(), refs.distinct()))
        }
        if (nodes.size < 2 || nodes.size > 8) return null
        val ids = nodes.map { it.id }.toSet()
        if (nodes.any { n -> n.deps.any { it !in ids || it == n.id } }) return null
        for (n in nodes.filter { it.op == "send" }) {
            val p = n.args.split(Regex("\\s+"))
            if (nodes.first { it.id == p[p.size - 2] }.op != "contact" || nodes.first { it.id == p.last() }.op !in setOf("write", "info")) return null
        }
        for (n in nodes.filter { it.op == "show" }) if (nodes.first { it.id == n.deps[0] }.op !in LINKS) return null
        return if (waves(nodes) == null) null else nodes
    }

    /** Rounds of jobs: everything in a round can run together; a round waits for the ones before it. Null on a loop. */
    fun waves(nodes: List<Node>): List<List<Node>>? {
        val done = HashSet<String>()
        val left = nodes.toMutableList()
        val out = ArrayList<List<Node>>()
        while (left.isNotEmpty()) {
            val ready = left.filter { n -> n.deps.all { it in done } }
            if (ready.isEmpty()) return null
            out.add(ready); left.removeAll(ready); done.addAll(ready.map { it.id })
        }
        return out
    }

    fun fill(text: String, results: Map<String, String>): String =
        Regex("\\{([A-Z])\\}").replace(text) { results[it.groupValues[1]] ?: it.value }

    private fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")
    private val HERE = Regex("^(?:here|my (?:place|location|current location)|current location|where i am|me)$", RegexOption.IGNORE_CASE)

    /** "here -> Dapoli" -> a directions link (from your own location when it's "here"). */
    fun routeUrl(args: String): String {
        val from = args.substringBefore("->").trim()
        val to = args.substringAfter("->").trim()
        val origin = if (from.isEmpty() || HERE.matches(from)) "" else "&origin=${enc(from)}"
        return "https://www.google.com/maps/dir/?api=1$origin&destination=${enc(to)}&travelmode=driving"
    }

    fun placeUrl(q: String) = "https://www.google.com/maps/search/?api=1&query=${enc(q)}"
    fun searchUrl(q: String) = "https://www.google.com/search?q=${enc(q)}"

    /** "send telegram B C" -> ("telegram", "B", "C"). */
    fun sendParts(args: String): Triple<String, String, String> {
        val p = args.trim().split(Regex("\\s+"))
        return Triple(p.dropLast(2).joinToString(" ").lowercase(), p[p.size - 2], p.last())
    }

    /** Plain words for the log: what runs together. */
    fun describe(nodes: List<Node>): String = waves(nodes).orEmpty().joinToString(" → ") { w -> w.joinToString(" + ") { "${it.id}:${it.op}" } }
}
