package com.vajra.agent

/**
 * The app map (pure, unit-tested): screens of each app and the taps that lead from one to another, like a road map.
 * Learned while you use Vajra and by the exploration robot on the emulator; shipped in assets/knowledge/appmap.tsv.
 * Getting to a known screen is then a route search (no AI): "screen timeout" → Settings → Display → (Screen timeout).
 */
class AppMapText {
    data class Node(val key: String, val app: String, val title: String, val labels: Set<String>)
    data class Edge(val from: String, val to: String, val tap: String, var ok: Int, var fail: Int)

    val nodes = LinkedHashMap<String, Node>()
    val edges = ArrayList<Edge>()

    fun see(node: Node) {
        val old = nodes[node.key]
        nodes[node.key] = if (old == null) node else old.copy(labels = (old.labels + node.labels).take(80).toSet())
    }

    /** A tap on [tap] (a label) took [from] to [to]: worked or not. */
    fun record(from: String, to: String, tap: String, worked: Boolean) {
        if (from == to || tap.isBlank()) return
        val e = edges.firstOrNull { it.from == from && it.tap.equals(tap, true) && it.to == to }
            ?: Edge(from, to, tap, 0, 0).also { edges.add(it) }
        if (worked) e.ok++ else e.fail++
    }

    private fun trusted(e: Edge) = e.ok > e.fail

    /** Fewest taps from one screen to another over trusted roads; null if no road is known. */
    fun route(from: String, to: String, maxHops: Int = 8): List<Edge>? {
        if (from == to) return emptyList()
        val prev = HashMap<String, Edge>()
        val queue = ArrayDeque(listOf(from))
        val seen = hashSetOf(from)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (e in edges.filter { it.from == cur && trusted(it) }) {
                if (!seen.add(e.to)) continue
                prev[e.to] = e
                if (e.to == to) {
                    val path = ArrayList<Edge>()
                    var k = to
                    while (k != from) { val step = prev.getValue(k); path.add(0, step); k = step.from }
                    return if (path.size <= maxHops) path else null
                }
                queue.addLast(e.to)
            }
        }
        return null
    }

    /**
     * The screen a request is about: the one whose title and items share the most words with it, in [app] if given.
     * "change the screen timeout to 2 minutes" → the Display screen (it has "Screen timeout"). Null if nothing fits well.
     */
    fun target(goal: String, app: String?): Node? {
        val want = words(goal)
        if (want.isEmpty()) return null
        var best: Node? = null; var bestScore = 0.0
        for (n in nodes.values) {
            if (app != null && !n.app.equals(app, true)) continue
            val title = words(n.title)
            // An item on the screen that carries several of the words counts most ("screen timeout").
            val item = n.labels.maxOfOrNull { l -> words(l).count { it in want } } ?: 0
            val anywhere = want.count { w -> n.labels.any { w in words(it) } }
            val score = item * 2.0 + anywhere + title.count { it in want } * 1.5
            if (item >= 2 || (item >= 1 && anywhere >= 2) || title.count { it in want } >= 1) {
                if (score > bestScore) { bestScore = score; best = n }
            }
        }
        return best
    }

    // ---- storage: plain lines, small and diff-friendly (N = screen, E = road) ----
    fun save(): String = buildString {
        for (n in nodes.values) append("N\t").append(n.key).append('\t').append(n.app).append('\t').append(clean(n.title)).append('\t')
            .append(n.labels.joinToString("|") { clean(it) }).append('\n')
        for (e in edges) append("E\t").append(e.from).append('\t').append(e.to).append('\t').append(clean(e.tap)).append('\t')
            .append(e.ok).append('\t').append(e.fail).append('\n')
    }

    fun load(text: String): AppMapText {
        for (line in text.lineSequence()) {
            val p = line.split('\t')
            when {
                p.size >= 5 && p[0] == "N" -> see(Node(p[1], p[2], p[3], p[4].split('|').filter { it.isNotBlank() }.toSet()))
                p.size >= 6 && p[0] == "E" -> {
                    val e = edges.firstOrNull { it.from == p[1] && it.to == p[2] && it.tap == p[3] }
                    if (e == null) edges.add(Edge(p[1], p[2], p[3], p[4].toIntOrNull() ?: 0, p[5].toIntOrNull() ?: 0))
                    else { e.ok += p[4].toIntOrNull() ?: 0; e.fail += p[5].toIntOrNull() ?: 0 }
                }
            }
        }
        return this
    }

    companion object {
        private val STOP = setOf("the", "a", "an", "to", "on", "in", "of", "and", "for", "my", "me", "it", "is", "with", "that", "this", "please",
            "open", "go", "change", "set", "turn", "make", "show", "find", "settings", "setting", "app", "page", "screen's", "then", "can", "you")
        fun words(s: String): Set<String> =
            s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(Regex("\\s+")).filter { it.length > 1 && it !in STOP }.map { it.trimEnd('s') }.toSet()

        private fun clean(s: String) = s.replace(Regex("[\\t\\n|]"), " ").trim().take(60)

        private val CHROME = Regex("^(?:navigate up|back|more options|search|menu|open navigation drawer|close|done|ok)$", RegexOption.IGNORE_CASE)

        /**
         * Which screen this is, stable across visits: the app plus its title bar words (the labels at the top), or the first
         * few labels when there's no title bar. [elements] is VajraService.snapshot()'s list.
         */
        fun key(app: String, elements: String): Pair<String, String> {
            val infos = AgentText.infos(elements)
            val labels = AgentText.labels(elements)
            val top = labels.filter { (id, l) -> l.isNotBlank() && l != "(no label)" && (infos[id]?.y ?: 999) <= 130 && !CHROME.matches(l.trim()) && l.length <= 40 }
                .toSortedMap().values.take(3)
            val title = (top.ifEmpty {
                labels.filter { (id, l) -> l.isNotBlank() && l != "(no label)" && (infos[id]?.y ?: 999) <= 260 && l.length <= 40 && !CHROME.matches(l.trim()) }
                    .toSortedMap().values.take(3)
            }).joinToString(" · ")
            return "$app|${title.lowercase()}" to title
        }

        private val PRIVATE = Regex("\\d{5,}|@|\\+\\d")

        /** Labels worth keeping for a screen (menu items, buttons, headings), lower-cased; no numbers, emails or long text. */
        fun keepLabels(elements: String): Set<String> =
            AgentText.labels(elements).values.flatMap { it.split(" | ", " · ") }.map { it.trim() }
                .filter { it.isNotBlank() && it != "(no label)" && it.length <= 40 && it.split(' ').size <= 6 && !PRIVATE.containsMatchIn(it) }
                .map { it.lowercase() }.distinct().take(80).toSet()

        /** The name to tap again later: the first part of a label ("Display · Brightness" -> "Display"); null if private/unusable. */
        fun tapName(label: String): String? = label.split(" | ", " · ").firstOrNull()?.trim()
            ?.takeIf { it.isNotBlank() && it != "(no label)" && it.length <= 40 && !PRIVATE.containsMatchIn(it) }
    }
}
