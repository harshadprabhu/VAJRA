package com.vajra.agent

/**
 * Getting ready while you're still talking. From the words heard so far, works out which app you want
 * and who you're writing to, so Vajra can open the app (and the chat) before you finish the sentence.
 * Follows changes of mind: "WhatsApp... no no, Telegram... no, just normal SMS" ends on Messages.
 *
 * Only ever used for harmless, undoable steps (opening an app or a chat). Typing and sending wait for
 * the whole sentence. Pure Kotlin, so it's unit-tested on a computer.
 */
object PrepText {
    data class Prep(val app: String?, val contact: String?)

    /** Spoken names -> the app's real name. Order matters: longer phrases first. */
    private val APPS: List<Pair<String, Regex>> = listOf(
        "Messages" to Regex("\\b(?:(?:normal|simple|plain|regular) )?(?:sms|text message|messages app|messages|message app|normal message)\\b"),
        "WhatsApp" to Regex("\\b(?:whats ?app|what's ?app|watsapp|whatsap|wattsapp)\\b"),
        "Telegram" to Regex("\\b(?:telegram|tele gram)\\b"),
        "YouTube" to Regex("\\b(?:youtube|you tube)\\b"),
        "Instagram" to Regex("\\b(?:instagram|insta)\\b"),
        "Signal" to Regex("\\bsignal app\\b|\\bon signal\\b"),
        "Gmail" to Regex("\\b(?:gmail|g mail|email|e-mail)\\b"),
        "Messenger" to Regex("\\bmessenger\\b"),
        "Slack" to Regex("\\bslack\\b"),
        "Teams" to Regex("\\b(?:microsoft teams|ms teams)\\b"),
        "Snapchat" to Regex("\\bsnapchat\\b"),
        "Spotify" to Regex("\\bspotify\\b"),
        "Chrome" to Regex("\\bchrome\\b"),
        "Maps" to Regex("\\b(?:google maps|maps)\\b"),
    )

    /** Apps where Vajra can open the person's chat early. */
    val CHAT_APPS = setOf("WhatsApp", "Messages")
    private val MESSAGING = setOf("WhatsApp", "Messages", "Telegram", "Instagram", "Signal", "Messenger", "Slack", "Teams", "Snapchat", "Gmail")

    private val CORRECTION = Regex("\\b(?:no|nope|nah|nahi|nahin|not|actually|i mean|sorry|wait|rather|or rather|change (?:it )?to|make (?:it|that))\\b")
    private val NEGATION = Regex("\\b(?:not|nahi|nahin|don't use|dont use|no)\\s+$")
    private val LEADING = Regex("\\b(?:on|in|via|through|using|use|open|with|launch|from)\\s+$")
    private val TRAILING = Regex("^\\s+(?:pe|par|pr|instead|me|mein)\\b")
    /** Where the message itself starts: app names after this are part of what you're saying. */
    private val BODY = Regex("\\b(?:about|saying|that|regarding|ki|ke baare|tell(?:ing)? (?:him|her|them)|and (?:say|tell|ask)|message is|asking|bolo|likho)\\b")

    private val STOP = setOf(
        "on", "in", "via", "through", "using", "about", "saying", "that", "regarding", "and", "then", "the", "a", "an", "my", "me",
        "ki", "ke", "ko", "se", "pe", "par", "message", "messages", "text", "msg", "sms", "whatsapp", "telegram", "please", "today",
        "now", "to", "for", "him", "her", "them", "us", "it", "this", "is", "of", "with", "send", "tell", "ask", "say", "no", "not",
        "nahi", "actually", "wait", "sorry", "just", "normal", "instead", "chat", "group", "app", "quick", "short", "new", "also",
        "hi", "hello", "hey", "good", "morning", "night", "bro", "karo", "kar", "do", "bhejo", "bhej", "i", "we", "you",
    )

    /** For anything the rules above don't know: the fast AI names one safe first step. */
    const val AI_PROMPT = "You help a phone assistant get ready while the user is still speaking. You get the words heard so far " +
        "(possibly unfinished, possibly with changes of mind like 'no no, X') and the app on screen. Reply with ONE line: " +
        "the single safe first step that will certainly be needed.\n" +
        "open <app name>  - an app the user clearly means to use (any app: editors, banking, shopping, games...)\n" +
        "url <link>  - a web or maps page showing what they asked, for example " +
        "https://www.google.com/maps/dir/?api=1&origin=A&destination=B&travelmode=driving for a route (leave origin out for 'from here'), " +
        "https://www.google.com/maps/search/?api=1&query=X for a place, https://www.youtube.com/results?search_query=X, " +
        "https://www.google.com/search?q=X, or a site's own address\n" +
        "none  - if unsure, if the words so far aren't enough for this step, or if the step would send, post, buy, pay, call, " +
        "delete, type a message or change a setting.\n" +
        "After a change of mind only the latest choice counts. App names inside a message are not the app to open. " +
        "Encode spaces in links as +. No explanation."

    sealed class Step {
        data class Open(val app: String) : Step()
        data class Url(val url: String) : Step()
        object None : Step()
    }

    /** Reads the AI's one line. Anything else, or an unsafe link, is None. */
    fun parseAi(reply: String): Step {
        val line = reply.lineSequence().map { it.trim().trim('`', '"', '*') }.firstOrNull { it.isNotEmpty() } ?: return Step.None
        Regex("^open\\s+(.{2,40})$", RegexOption.IGNORE_CASE).matchEntire(line)?.let { m ->
            val app = m.groupValues[1].trim().trimEnd('.')
            return if (Regex("^(?:none|nothing|app|the app)$", RegexOption.IGNORE_CASE).matches(app)) Step.None else Step.Open(app)
        }
        Regex("^url\\s+(\\S+)$", RegexOption.IGNORE_CASE).matchEntire(line)?.let { m ->
            val u = m.groupValues[1].trimEnd('.', ',')
            return if (safeUrl(u)) Step.Url(u) else Step.None
        }
        return Step.None
    }

    /** Only links that show something: web pages and map places. Never pay, call, message or app-internal links. */
    fun safeUrl(u: String): Boolean {
        if (u.length > 600) return false
        val m = Regex("^(https?)://([^/?#]+)", RegexOption.IGNORE_CASE).find(u) ?: return u.startsWith("geo:", true)
        val host = m.groupValues[2].lowercase()
        if (Regex("(?:^|\\.)(?:wa\\.me|whatsapp\\.com|t\\.me|telegram\\.me|paypal\\.com|paytm\\.com|phonepe\\.com|razorpay\\.com)$").containsMatchIn(host)) return false
        if (Regex("[?&](?:text|body|message|amount|pay|upi)=", RegexOption.IGNORE_CASE).containsMatchIn(u)) return false
        return !host.contains('@')
    }

    fun prep(heard: String): Prep {
        val c = heard.lowercase().replace(Regex("[,.!?;:]"), " ").replace(Regex("\\s+"), " ").trim()
        if (c.isEmpty()) return Prep(null, null)
        val body = BODY.find(c)?.range?.first ?: Int.MAX_VALUE
        val firstWordsEnd = c.split(' ').take(4).joinToString(" ").length

        var app: String? = null
        var appAt = -1
        val mentions = APPS.flatMap { (name, re) -> re.findAll(c).map { Triple(it.range.first, it.range.last, name) }.toList() }
            .sortedBy { it.first }
            // one mention per spot ("messages app" is not also "app")
            .fold(ArrayList<Triple<Int, Int, String>>()) { acc, m -> if (acc.none { m.first <= it.second }) acc.add(m); acc }
        for ((start, end, name) in mentions) {
            val before = c.substring(0, start)
            if (NEGATION.containsMatchIn(before) && !Regex("\\bno\\s+$").containsMatchIn(before)) continue // "not WhatsApp"
            val recentWords = before.trim().split(' ').takeLast(3).joinToString(" ")
            val corrected = CORRECTION.containsMatchIn(recentWords) || TRAILING.find(c.substring(end + 1))?.value?.contains("instead") == true
            val headish = start < body && (start <= firstWordsEnd || LEADING.containsMatchIn(before) || TRAILING.containsMatchIn(c.substring(end + 1)))
            if (corrected || headish) { app = name; appAt = start }
        }

        // Who it's for: "to Prajwal Bakshi ...", "WhatsApp Prajwal ...", "message Prajwal ...", "Prajwal ko ...".
        var contact: String? = null
        if (app in MESSAGING) {
            val head = if (body == Int.MAX_VALUE) c else c.substring(0, body)
            val tailOpen = body == Int.MAX_VALUE // the name might still be growing ("prajwal" -> "prajwal bakshi")
            val words = head.split(' ').filter { it.isNotBlank() }
            fun nameAt(i: Int): String? {
                val parts = ArrayList<String>()
                var j = i
                while (j < words.size && parts.size < 3 && words[j] !in STOP && words[j].all { it.isLetter() || it == '\'' }) { parts.add(words[j]); j++ }
                if (parts.isEmpty()) return null
                // Complete only when something follows it, so a half-heard name isn't opened.
                if (j >= words.size && tailOpen) return null
                return parts.joinToString(" ")
            }
            for (i in words.indices) {
                val w = words[i]
                val prevIsAppWord = APPS.any { (n, re) -> n in MESSAGING && re.matches(w) }
                if (w == "to" || w in setOf("message", "text", "msg", "ping", "tell", "whatsapp", "sms") || prevIsAppWord)
                    nameAt(i + 1)?.let { contact = it }
                if (w == "ko" && i > 0) {
                    val back = words.subList(maxOf(0, i - 2), i).filter { it !in STOP }
                    if (back.isNotEmpty() && back.size == minOf(2, i)) contact = back.joinToString(" ")
                    else if (words[i - 1] !in STOP) contact = words[i - 1]
                }
            }
        }
        if (appAt < 0) app = null
        return Prep(app, contact?.takeIf { it.length >= 2 })
    }
}
