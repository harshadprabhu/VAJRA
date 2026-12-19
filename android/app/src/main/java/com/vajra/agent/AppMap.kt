package com.vajra.agent

import java.io.File

/**
 * The app map on the phone: this phone's own roads (files/appmap.tsv) plus the shared map that ships inside Vajra
 * (assets/knowledge/appmap.tsv, built by the exploration robot and test runs). Recorded while the agent works: a single
 * tap that turns screen A into screen B is a road. Used before the AI: if the request names a screen on the map, Vajra
 * drives there by name, checking every hop, and the AI only does what's left.
 * Stays on the phone (CLAUDE.md privacy rule); labels with long numbers or emails are never kept.
 */
object AppMap {
    @Volatile private var map: AppMapText? = null
    @Volatile private var dirty = 0

    private fun file(s: VajraService) = File(s.filesDir, "appmap.tsv")

    fun get(s: VajraService): AppMapText = map ?: synchronized(this) {
        map ?: AppMapText().also { m ->
            try { m.load(s.assets.open("knowledge/appmap.tsv").bufferedReader().use { it.readText() }) } catch (_: Exception) {}
            try { file(s).takeIf { it.exists() }?.let { m.load(it.readText()) } } catch (_: Exception) {}
            map = m
        }
    }

    /** This screen: kept on the map; returns its key. */
    fun observe(s: VajraService, app: String, elements: String): String {
        val (key, title) = AppMapText.key(app, elements)
        get(s).see(AppMapText.Node(key, app, title, AppMapText.keepLabels(elements)))
        return key
    }

    fun record(s: VajraService, from: String, to: String, label: String, worked: Boolean) {
        val tap = AppMapText.tapName(label) ?: return
        get(s).record(from, to, tap, worked)
        if (++dirty >= 3) save(s)
    }

    fun save(s: VajraService) = try {
        dirty = 0
        // Only this phone's learning goes to the file; the shared map is re-read from assets each start.
        file(s).writeText(get(s).save())
    } catch (_: Exception) {}

    /**
     * Drives to the screen the goal is about, if the map knows a road from here. Returns the screen's title when it got
     * there, null otherwise (nothing done, or it stopped at the first hop that didn't land where the map said).
     */
    fun go(s: VajraService, goal: String, log: (String) -> Unit): String? {
        val m = get(s)
        val app = s.currentPackage()
        val here = observe(s, app, s.snapshot())
        val target = m.target(goal, app) ?: return null
        if (target.key == here) return target.title
        val road = m.route(here, target.key) ?: return null
        log("App map: ${road.size} taps to \"${target.title}\" (${road.joinToString(" → ") { it.tap }})")
        var at = here
        for (e in road) {
            if (Agent.halting) return null
            if (s.tapAnyLabel(listOf(e.tap), ocrFallback = false) == null && s.scrollAndTap(listOf(e.tap), 3) == null) {
                m.record(at, e.to, e.tap, false); save(s); return null
            }
            s.waitForSettle(900)
            val now = observe(s, s.currentPackage(), s.snapshot())
            m.record(at, now, e.tap, now == e.to)
            if (now != e.to) { save(s); log("App map: \"${e.tap}\" didn't lead where expected; the agent takes over"); return null }
            at = now
        }
        save(s)
        return target.title
    }
}
