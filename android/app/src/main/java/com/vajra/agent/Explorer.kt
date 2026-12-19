package com.vajra.agent

/**
 * The exploration robot (emulator only, started by TestReceiver TEST_EXPLORE): opens an app and taps through its menus
 * like a curious person, breadth first, recording every road on the app map. It never taps anything that could change,
 * send, buy, delete or call (no switches, no text boxes, nothing risky), and goes back after each screen.
 * The map it builds is exported with TEST_DUMP and merged into the shared map that ships in Vajra.
 */
object Explorer {
    private val UNSAFE = Regex(
        "\\b(?:delete|remove|erase|reset|clear|format|factory|uninstall|install|update|buy|pay|purchase|order|subscribe|send|call|dial|" +
            "post|share|publish|sign ?out|log ?out|sign ?in|log ?in|add account|block|report|turn off|turn on|disable|enable|restart|" +
            "power|shut ?down|reboot|emergency|sos|camera|record|download|backup|restore|transfer|developer|feedback|rate)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val CHROME = Regex("^(?:navigate up|back|more options|search|close|done|ok|cancel|allow|deny)$", RegexOption.IGNORE_CASE)

    fun run(s: VajraService, appName: String, maxScreens: Int = 40, maxDepth: Int = 3, log: (String) -> Unit): String {
        log("Explorer: mapping $appName")
        s.launch(appName); s.waitForSettle(2500)
        val app = s.currentPackage()
        val home = AppMap.observe(s, app, s.snapshot())
        val done = HashSet<String>()
        var screens = 0
        // Each entry: the taps from the app's first screen to reach a screen still to explore.
        val queue = ArrayDeque(listOf(emptyList<String>()))
        while (queue.isNotEmpty() && screens < maxScreens && !Agent.halting) {
            val road = queue.removeFirst()
            if (!reach(s, appName, road)) continue
            val elements = s.snapshot()
            val here = AppMap.observe(s, app, elements)
            if (!done.add(here)) continue
            screens++
            if (road.size >= maxDepth) continue
            val infos = AgentText.infos(elements)
            val names = AgentText.labels(elements).filter { (id, l) ->
                val f = infos[id]?.flags.orEmpty()
                "tap" in f && "input" !in f && "on" !in f && "off" !in f && "disabled" !in f && "popup" !in f &&
                    (infos[id]?.y ?: 0) in 80..940 && AppMapText.tapName(l)?.let { !UNSAFE.containsMatchIn(l) && !CHROME.matches(it) } == true
            }.values.mapNotNull { AppMapText.tapName(it) }.distinct().take(12)
            for (name in names) {
                if (Agent.halting || screens >= maxScreens) break
                if (s.currentPackage() != app || AppMap.observe(s, app, s.snapshot()) != here) { if (!reach(s, appName, road)) break }
                if (s.tapAnyLabel(listOf(name), ocrFallback = false) == null) continue
                s.waitForSettle(1200)
                val pkg = s.currentPackage()
                val after = AppMap.observe(s, pkg, s.snapshot())
                if (pkg == app && after != here) {
                    AppMap.record(s, here, after, name, true)
                    if (after !in done) queue.addLast(road + name)
                }
                s.global("back"); s.waitForSettle(900)
            }
        }
        AppMap.save(s)
        val m = AppMap.get(s)
        log("Explorer: $appName done: $screens screens, ${m.edges.count { it.from.startsWith("$app|") }} roads (start: $home)")
        return "Mapped $screens screens of $appName"
    }

    /** From the app's first screen, tap the road again (fresh start each time, so back-stack surprises don't matter). */
    private fun reach(s: VajraService, appName: String, road: List<String>): Boolean {
        s.global("home"); s.waitForSettle(600)
        s.launch(appName); s.waitForSettle(1800)
        for (name in road) {
            if (s.tapAnyLabel(listOf(name), ocrFallback = false) == null) return false
            s.waitForSettle(1200)
        }
        return true
    }
}
