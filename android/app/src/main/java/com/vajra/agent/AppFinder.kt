package com.vajra.agent

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.UserHandle
import android.os.UserManager

/**
 * Finds any installed app by a spoken name, including apps in a Work profile
 * or Secure Folder (company apps often live there), with forgiving matching:
 * "k r t" -> "KRT", "whats app" -> "WhatsApp", small typos allowed.
 */
class AppFinder(private val context: Context) {

    data class App(val label: String, val component: ComponentName, val user: UserHandle) {
        val packageName: String get() = component.packageName
    }

    private val launcher = context.getSystemService(LauncherApps::class.java)

    /**
     * Every launchable app. Reading app names from Android is slow (it loads each app's resources),
     * so the list is kept for 2 minutes; installs and removals show up after that.
     */
    fun all(): List<App> {
        val now = System.currentTimeMillis()
        cached?.let {
            // Never make a command wait for this: use the list we have, refresh it in the background.
            if (now - cachedAt > 120_000) refreshInBackground()
            return it
        }
        return load().also { cached = it; cachedAt = System.currentTimeMillis() }
    }

    /** Loads the list ahead of time (called when Vajra starts), so the first command is fast too. */
    fun refreshInBackground() {
        if (refreshing) return
        refreshing = true
        Thread {
            try { load().let { cached = it; cachedAt = System.currentTimeMillis() } } catch (_: Exception) {} finally { refreshing = false }
        }.apply { priority = Thread.MIN_PRIORITY; start() }
    }

    private fun load(): List<App> {
        val users = try {
            context.getSystemService(UserManager::class.java).userProfiles
        } catch (_: Exception) {
            listOf(android.os.Process.myUserHandle())
        }
        val apps = ArrayList<App>()
        for (u in users) {
            try {
                launcher.getActivityList(null, u).forEach {
                    apps.add(App(it.label.toString(), it.componentName, u))
                }
            } catch (_: Exception) {
            }
        }
        return apps
    }

    private fun squash(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    /** Best match for a spoken app name, or null. */
    /** Best match for a spoken app name. Several words must match closely ("a new conversation" is not an app). */
    fun find(spoken: String): App? = findScored(spoken)?.takeIf {
        it.second >= if (spoken.trim().split(Regex("\\s+")).size >= 2) 70 else 30
    }?.first

    /**
     * Finds an installed app named anywhere in a sentence, e.g.
     * "check my portfolio in market wolf" -> MarketWolf. Only confident matches.
     */
    fun findMentioned(sentence: String): App? {
        val words = sentence.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(Regex("\\s+"))
            .filter { it.isNotBlank() && it !in COMMON }
        var best: Pair<App, Int>? = null
        for (n in 3 downTo 1) {
            for (i in 0..words.size - n) {
                val phrase = words.subList(i, i + n).joinToString(" ")
                if (phrase.replace(" ", "").length < 3) continue
                val hit = findScored(phrase) ?: continue
                if (hit.second >= 70 && (best == null || hit.second > best.second)) best = hit
            }
        }
        return best?.first
    }

    private val COMMON = setOf(
        "open", "the", "a", "an", "my", "in", "on", "to", "and", "then", "please", "app", "check", "show",
        "go", "find", "search", "for", "me", "it", "this", "that", "with", "of", "from", "at", "is",
    )

    fun findScored(spoken: String): Pair<App, Int>? {
        val best = findScoredIn(all(), spoken)
        // Not found: maybe it was just installed. Look again with a fresh list (at most every 5 s).
        if ((best == null || best.second < 70) && System.currentTimeMillis() - cachedAt > 5_000) {
            cached = null
            return findScoredIn(all(), spoken) ?: best
        }
        return best
    }

    private fun findScoredIn(apps: List<App>, spoken: String): Pair<App, Int>? {
        if (apps.isEmpty()) return null
        val want = spoken.trim().lowercase()
        val wantSq = squash(spoken)
        if (wantSq.isEmpty()) return null

        fun score(a: App): Int {
            val l = a.label.lowercase()
            val lSq = squash(a.label)
            return when {
                l == want || lSq == wantSq -> 100
                lSq.startsWith(wantSq) -> 85
                l.split(Regex("\\s+")).any { squash(it) == wantSq } -> 80
                lSq.contains(wantSq) && wantSq.length >= 3 -> 70
                wantSq.contains(lSq) && lSq.length >= 3 -> 60   // "open the krt app please"
                initials(a.label) == wantSq && wantSq.length >= 2 -> 55
                else -> {
                    val d = distance(lSq, wantSq)
                    val tolerance = if (wantSq.length <= 4) 1 else 2
                    if (d <= tolerance) 50 - d * 10 else 0
                }
            }
        }
        return apps.map { it to score(it) }.filter { it.second > 0 }.maxByOrNull { it.second }
    }

    fun findByPackage(pkg: String): App? = all().firstOrNull { it.packageName == pkg }

    companion object {
        @Volatile private var cached: List<App>? = null
        @Volatile private var refreshing = false
        @Volatile private var home: String? = null
        @Volatile private var cachedAt = 0L
        private val labels = java.util.concurrent.ConcurrentHashMap<String, String>()
    }

    fun launch(app: App) {
        launcher.startMainActivity(app.component, app.user, null, null)
    }

    /** The name of the app a package belongs to (asked once per package, then remembered). */
    fun labelOf(pkg: String): String = labels.getOrPut(pkg) {
        findByPackage(pkg)?.label ?: try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) { pkg }
    }

    /** The phone's home screen app, so "open X" on the home screen launches X. */
    fun homePackage(): String? = home ?: context.packageManager
        .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        ?.activityInfo?.packageName.also { home = it }

    /** A few installed app names close to what was said, for helpful error messages. */
    fun suggestions(spoken: String, n: Int = 3): List<String> {
        val w = squash(spoken)
        return all().map { it.label }.distinct()
            .sortedBy { distance(squash(it).take(w.length + 2), w) }.take(n)
    }

    private fun initials(label: String) =
        label.split(Regex("[\\s\\-_.]+")).filter { it.isNotEmpty() }.joinToString("") { it.take(1) }.lowercase()

    private fun distance(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }
}
