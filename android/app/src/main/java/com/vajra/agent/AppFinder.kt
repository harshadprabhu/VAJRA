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

    fun all(): List<App> {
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
    fun find(spoken: String): App? = findScored(spoken)?.first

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
        val apps = all()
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

    fun launch(app: App) {
        launcher.startMainActivity(app.component, app.user, null, null)
    }

    fun labelOf(pkg: String): String = findByPackage(pkg)?.label ?: pkg

    /** The phone's home screen app, so "open X" on the home screen launches X. */
    fun homePackage(): String? = context.packageManager
        .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        ?.activityInfo?.packageName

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
