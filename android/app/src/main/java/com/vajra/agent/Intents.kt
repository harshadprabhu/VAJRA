package com.vajra.agent

import org.json.JSONObject

/**
 * Instant understanding of everyday English commands, without asking a model.
 * "open WhatsApp and scroll down" -> [launch WhatsApp] [scroll down].
 * Anything not recognised here goes to the AI model.
 */
object Intents {

    /** Splits "open gallery and then show the first photo" into clauses. */
    /**
     * Speech-to-text writes pauses as commas: "set an alarm at 11 pm, directions to Dadar" is two requests, but the alarm
     * rule used to swallow the whole line and the directions were lost. A comma starts a new part only when what follows
     * is a request a rule understands, and never inside a message ("tell mom hi, how are you").
     */
    private fun splitCommas(part: String): List<String> {
        val segs = part.split(Regex(",\\s+"))
        if (segs.size < 2) return listOf(part)
        val out = ArrayList<String>()
        for (seg in segs) {
            val s = Lang.normalise(seg).ifBlank { seg }
            val last = out.lastOrNull()
            val isRequest = s.split(" ").size >= 2 && (Rules.everyday(s) != null || Rules.skill(s) != null || parse(s) != null)
            if (last == null || !isRequest || Rules.skill(last)?.kind == "message") {
                if (last == null) out.add(s) else out[out.size - 1] = "$last, $seg"
            } else out.add(s)
        }
        return out
    }

    private val MSG_PART = Regex("^(?:send|message|text|whatsapp|sms|ping|drop|tell|reply|write|msg)\\b.*\\b(?:saying|that|says|to)\\b", RegexOption.IGNORE_CASE)

    fun clauses(command: String): List<String> {
        val parts = command.split(Regex("\\s*(?:,\\s*)?\\b(?:and then|then|and|after that|aur|phir)\\b\\s*", RegexOption.IGNORE_CASE))
            // A dictated question keeps its "?" in a message part ("... message Dad saying lunch at 1?").
            .map { it.trim().trim('.', '!', ',').let { t -> if (MSG_PART.containsMatchIn(t)) t else t.trim('?', ',', '.') }.replace(Regex("^(?:also|and also|after that|then)\\s+", RegexOption.IGNORE_CASE), "").trim() }
            .map { p -> Lang.normalise(p).ifBlank { p } }
            .filter { it.isNotEmpty() }
            .flatMap { splitCommas(it) }
            .flatMap { splitOpenIn(it) }
            .toMutableList()
        // "open maps and search for Powai" is one Maps search (Maps' own search box isn't needed; the place link opens Maps there).
        for (i in parts.size - 2 downTo 0) {
            if (Regex("^(?:open|launch|go to) (?:the )?(?:google )?maps?(?: app)?$", RegexOption.IGNORE_CASE).matches(parts[i]))
                Regex("^(?:search|look|find)(?: for| up)? (.+)$", RegexOption.IGNORE_CASE).matchEntire(parts[i + 1])?.let {
                    parts[i] = "find ${it.groupValues[1]} on google maps"; parts.removeAt(i + 1)
                }
        }
        // "message Karthik and tell them good night": the second part is what to say, not a new command.
        for (i in parts.size - 1 downTo 1) {
            if (Regex("^(?:tell|let|ask) (?:him|her|them)\\b|^(?:say|write)\\b(?! (?:on|in)\\b)", RegexOption.IGNORE_CASE).containsMatchIn(parts[i]) &&
                Regex("^(?:message|text|whatsapp|sms|ping|msg|send|drop|write)\\b", RegexOption.IGNORE_CASE).containsMatchIn(parts[i - 1]) &&
                !Regex("\\b(?:saying|that|says)\\b", RegexOption.IGNORE_CASE).containsMatchIn(parts[i - 1])) {
                parts[i - 1] = parts[i - 1] + " and " + parts[i]; parts.removeAt(i)
            }
        }
        // "tap on network and internet", "open terms and conditions": a short tail that isn't a new
        // action belongs to the name before it, not a second command.
        var k = 1
        while (k < parts.size) {
            val prevTaps = Regex("^(?:tap|click|press|select|choose|hit|open|go to|show)\\b", RegexOption.IGNORE_CASE).containsMatchIn(parts[k - 1])
            val tail = parts[k]
            if (prevTaps && tail.split(" ").size <= 3 && !ACTION_START.containsMatchIn(tail)) {
                parts[k - 1] = parts[k - 1] + " and " + tail
                parts.removeAt(k)
            } else k++
        }
        // "take a screenshot and send it to andy" -> the second part sends THAT screenshot / photo.
        for (i in 1 until parts.size) {
            val prev = parts[i - 1].lowercase()
            val m = Regex("^(?:send|share|forward|whatsapp)(?: it| this| that)? (?:to|with) (.+)$", RegexOption.IGNORE_CASE).matchEntire(parts[i]) ?: continue
            when {
                Regex("screen ?shot").containsMatchIn(prev) -> parts[i] = "send my latest screenshot to ${m.groupValues[1]}"
                Regex("\\b(?:photo|picture|selfie|pic)\\b").containsMatchIn(prev) -> parts[i] = "send my latest photo to ${m.groupValues[1]}"
            }
        }
        return parts
    }

    /** True when the words start with an action verb ("change...", "open...", "find..."). */
    fun startsWithAction(c: String) = ACTION_START.containsMatchIn(c.trim())

    /** Words that start a new command (so "and <this>" is a second step, not part of a name). */
    private val ACTION_START = Regex("^(?:open|close|exit|quit|tap|click|press|type|write|search|google|find|look|play|pause|resume|stop|send|message|text|whatsapp|call|dial|ring|set|turn|switch|enable|disable|go|come|scroll|swipe|take|click|add|remove|delete|read|show|start|create|make|draw|share|save|check|what|how|who|when|where|why|tell|put|mute|unmute|increase|decrease|raise|lower|volume|brightness|like|subscribe|skip|select|choose|copy|paste|back|home|wait|listen|reply|navigate|book|order|download|install|uninstall|remind|note|summari[sz]e|translate|record|capture|lock|unlock|restart|reboot|clear|refresh|reload|zoom|rotate|connect|disconnect|pair|join|leave|accept|decline|answer|hang|end|cancel|confirm|allow|deny|sign|log|login|logout|buy|pay|transfer|upload|attach|forward|edit|rename|move|pin|unpin|archive|block|unblock|report|follow|unfollow|comment|post|tweet|like|dislike|react|vote|rate|review|fill|enter|submit|choose|pick|use|ask|give|bring|let|do|try|keep|change|update|fix|show|hide|minimi[sz]e|maximi[sz]e|full ?screen|exit|erase|rub|undo|redo|drag|drop|long press|hold|pinch|colou?r|paint|highlight|shade|resize|crop|cut|flip|stretch|shrink|enlarge|double tap|swipe|slide|pull|push|scribble|sketch|trace|circle|underline|tick|untick|check|uncheck|expand|collapse|bigger|smaller)\\b", RegexOption.IGNORE_CASE)

    /** "open camera folder in gallery" -> "open gallery app", "open camera folder". */
    private fun splitOpenIn(clause: String): List<String> {
        val m = Regex("^(?:open|show|show me|go to|find)(?: the| my)? (.+?) (?:in|inside|from|on) (?:the |my )?(.+?)(?: app| application)?$",
            RegexOption.IGNORE_CASE).matchEntire(clause.trim()) ?: return listOf(clause)
        val item = m.groupValues[1]; val app = m.groupValues[2]
        if (app.split(" ").size > 3) return listOf(clause)
        // "find the best route from A to B", "show Dadar on the map", "find lofi videos on youtube": one search, not two steps.
        if (Regex("\\b(?:route|directions|way)\\b").containsMatchIn(item) || " to " in " $app " ||
            (!clause.trim().startsWith("open", true) && Regex("^(?:the )?(?:google )?maps?$|^youtube$|^google$", RegexOption.IGNORE_CASE).matches(app.trim())))
            return listOf(clause)
        return listOf("open $app app", "open $item")
    }

    private val polite = Regex(
        "^(?:(?:hey |ok |okay )?vajra[, ]*)?(?:please |can you |could you |would you |kindly |just )*",
        RegexOption.IGNORE_CASE
    )
    private val trailingPolite = Regex("\\s*(?:please|for me|now|right now)$", RegexOption.IGNORE_CASE)

    private fun normalise(clause: String): String =
        clause.trim().replace(polite, "").replace(trailingPolite, "").trim().lowercase()

    private fun act(type: String, vararg kv: Pair<String, Any>): JSONObject =
        JSONObject().put("type", type).apply { kv.forEach { (k, v) -> put(k, v) } }

    /** Returns the action for a simple clause, or null if the model is needed. */
    fun parse(clause: String): JSONObject? {
        val c = normalise(clause)
        if (c.isEmpty()) return null

        // Back / home / recents / notifications / screenshot / lock
        if (Regex("^(?:go |press )?back(?: button)?$|^go to (?:the )?previous (?:screen|page)$").matches(c))
            return act("back")
        if (Regex("^(?:go |take me )?(?:to )?(?:the )?home(?: screen| page)?$|^minimi[sz]e(?: everything| all)?$").matches(c))
            return act("home")
        if (Regex("^(?:show |open )?(?:the )?recent(?:s| apps)?$").matches(c))
            return act("recents")
        if (Regex("^(?:show|open|pull down)(?: the| my)? notifications?(?: panel)?$").matches(c))
            return act("notifications")
        if (Regex("^(?:take|capture|grab)?(?: a)? ?screen ?shot$").matches(c))
            return act("screenshot")
        if (Regex("^lock(?: the| my)?(?: phone| screen| device| mobile)?$|^(?:turn|switch) off(?: the)? (?:screen|display)$|^screen off$").matches(c))
            return act("lock")

        // Close everything: "close all apps", "clear recents"
        if (Regex("^(?:close|clear|kill) everything$").matches(c)) return act("close_all")
        if (Regex("^(?:clear|dismiss|remove)(?: all)?(?: my| the)? notifications?$").matches(c)) return act("clear_notifications")
        // Email: "check my mail", "open inbox"
        if (Regex("^(?:check|read|show|open|see)(?: my| the)? (?:e-?mails?|mails?|inbox|gmail)$").matches(c))
            return act("open", "name" to "Gmail", "explicit_app" to true, "spoken" to "gmail")
        // "youtube open", "whatsapp open please"
        Regex("^(.+?) (?:open|kholo|start|launch)$").matchEntire(c)?.let {
            val n = it.groupValues[1].replace(Regex("^(?:the|my) "), "")
            if (n.split(" ").size <= 3) return act("open", "name" to (APP_ALIASES[n] ?: n), "explicit_app" to (n in KNOWN_APPS && n !in IN_APP_TOO), "spoken" to n)
        }
        if (Regex("^(?:close|clear|kill|remove|swipe away|exit)(?: all| every)(?: the)?(?: open| running| recent| background)?(?: apps?| tabs?| windows?)?$|^clear(?: all)?(?: the)? recents?(?: apps)?$|^clear (?:all )?(?:background|running) apps$").matches(c))
            return act("close_all")

        // A web address: "open amazon.in", "go to google.com"
        Regex("^(?:open|go to|visit|load|browse|show)(?: the)?(?: website| site| page)? ((?:https?://)?[\\w-]+(?:\\.[\\w-]+)*\\.(?:com|in|org|net|co|io|ai|gov|edu|me|app|dev|info)(?:\\.[a-z]{2})?(?:/\\S*)?)$").matchEntire(c)?.let {
            return act("url", "url" to it.groupValues[1])
        }

        // A browser tab is closed inside the browser, not by closing the app.
        if (Regex("^(?:close|shut)(?: this| the| that| current)? tab$").matches(c)) return null

        // Close the current app: "close this", "close gallery", "exit", "quit the app"
        Regex("^(?:close|exit|quit|kill|shut)(?: down)?(?: the| this| that)?(?: (.+?))?$").matchEntire(c)?.let { m ->
            val what = m.groupValues[1].trim()
                .removeSuffix(" app").removeSuffix(" application").removeSuffix(" window").trim()
            val generic = what.isEmpty() || what in setOf("app", "application", "window", "it", "screen", "this", "page", "current app", "this one")
            return if (generic) act("close_app") else act("close_app", "app" to what)
        }

        // Scrolling, and swiping sideways ("next photo", "swipe left")
        Regex("^(?:scroll|swipe|go|move)(?: the page| the screen)? (up|down|left|right)(?: a bit| a little| more| again)?$").matchEntire(c)?.let {
            // Swiping left shows the NEXT item; scrolling left/right means the same as the finger.
            val d = it.groupValues[1]
            return act("scroll", "direction" to when {
                c.startsWith("swipe") && d == "left" -> "next"
                c.startsWith("swipe") && d == "right" -> "previous"
                d == "left" -> "previous"; d == "right" -> "next"; else -> d
            })
        }
        if (Regex("^(?:next|go to (?:the )?next) (?:photo|picture|image|pic|page|slide|story|reel|card|one)$").matches(c)) return act("scroll", "direction" to "next")
        if (Regex("^(?:previous|prev|last|go to (?:the )?previous) (?:photo|picture|image|pic|page|slide|story|card|one)$").matches(c)) return act("scroll", "direction" to "previous")
        if (Regex("^(?:scroll|keep scrolling|scroll more|more|show more|load more)$").matches(c)) return act("scroll", "direction" to "down")
        if (Regex("^(?:scroll |go )?(?:to )?(?:the )?bottom$").matches(c)) return act("scroll", "direction" to "down")
        if (Regex("^(?:scroll |go )?(?:to )?(?:the )?top$").matches(c)) return act("scroll", "direction" to "up")

        // Waiting
        Regex("^wait(?: for)? (\\d+)(?: seconds?| secs?)?$").matchEntire(c)?.let {
            return act("wait", "seconds" to it.groupValues[1].toInt())
        }

        // "open X": an app from the home screen, or something inside the current app.
        // Saying "app" ("open camera app") always means the app.
        Regex("^(?:open|launch|start|run|go to|show me|show|switch to|take me to|bring up|pull up)(?: the| my)? (.+?)$").matchEntire(c)?.let {
            var name = it.groupValues[1].trim()
                // "open chat with Andy", "open Andy's chat", "open the chat of Andy" -> "Andy"
                .replace(Regex("^(?:the )?(?:chat|conversation|messages?) (?:with|of|from) "), "")
                .replace(Regex("'s (?:chat|conversation|messages)$"), "")
                .replace(Regex("(?<=\\w) (?:chat|conversation)$"), "")
                .trim()
            val explicit = Regex("\\s(?:app|application)$").containsMatchIn(name) ||
                Regex("^(?:launch|start|run)\\b").containsMatchIn(c)
            name = name.replace(Regex("\\s(?:app|application)$"), "").trim()
            // Things like "the first photo", "that message" or "a new conversation" aren't apps: the agent works them out.
            if (name.split(" ").size > 4 || Regex("^(?:a|an|new|another|some|any)\\b", RegexOption.IGNORE_CASE).containsMatchIn(name) ||
                Regex("\\b(?:first|second|third|last|latest|recent one|newest|oldest|that|this|it)\\b").containsMatchIn(name)
            ) return null
            return act("open", "name" to (APP_ALIASES[name] ?: name), "explicit_app" to (explicit || (name in KNOWN_APPS && name !in IN_APP_TOO)), "spoken" to name)
        }
        // Just an app's name: "whatsapp", "youtube app"
        val bare = c.replace(Regex("\\s(?:app|application)$"), "")
        if (bare in KNOWN_APPS || (bare in APP_ALIASES && c.endsWith("app")))
            return act("open", "name" to (APP_ALIASES[bare] ?: bare), "explicit_app" to true, "spoken" to bare)
        return null
    }

    /** "Apps" that are websites: opened in Chrome when there's no app for them. */
    val WEB_APPS = mapOf(
        "excalidraw" to "https://excalidraw.com", "chatgpt" to "https://chatgpt.com", "claude" to "https://claude.ai",
        "figma" to "https://www.figma.com", "canva" to "https://www.canva.com", "draw.io" to "https://app.diagrams.net",
        "drawio" to "https://app.diagrams.net", "notion" to "https://www.notion.so", "google docs" to "https://docs.google.com",
        "google sheets" to "https://sheets.google.com", "miro" to "https://miro.com",
    )

    /** App names that are also things inside apps ("open camera" in Gallery = the Camera album). */
    private val IN_APP_TOO = setOf("camera", "photos", "settings", "files", "my files", "messages", "notes", "contacts",
        "calendar", "clock", "phone", "gallery", "maps", "x", "meet", "drive", "keep", "google")

    /** Apps people name all the time; saying one of these always means the app itself. */
    val KNOWN_APPS = setOf(
        "whatsapp", "youtube", "instagram", "insta", "facebook", "chrome", "gmail", "camera", "spotify",
        "telegram", "snapchat", "twitter", "x", "linkedin", "netflix", "hotstar", "jiohotstar", "prime video",
        "amazon", "flipkart", "myntra", "meesho", "swiggy", "zomato", "blinkit", "zepto", "uber", "ola", "rapido",
        "paytm", "phonepe", "gpay", "google pay", "bhim", "cred", "zerodha", "kite", "groww", "upstox",
        "calculator", "clock", "calendar", "contacts", "dialer", "play store", "google maps", "maps",
        "jiosaavn", "saavn", "gaana", "wynk", "youtube music", "yt music", "truecaller", "irctc", "makemytrip",
        "google", "gemini", "chatgpt", "claude", "teams", "outlook", "zoom", "google meet", "meet", "slack",
        "notes", "samsung notes", "keep", "google keep", "drive", "google drive", "photos", "google photos", "files",
        "my files", "settings", "gallery", "messages", "phone", "marketwolf", "galaxy store", "bixby", "yt",
        "excalidraw", "samsung notes", "figma", "canva", "notion", "miro",
    )

    /** Short readable form for logs and tests: open(name=Gallery, app) */
    fun describe(a: JSONObject): String {
        val keys = a.keys().asSequence().filter { it != "type" && it != "spoken" }.toList().sorted()
        return a.optString("type") + if (keys.isEmpty()) "" else keys.joinToString(", ", "(", ")") { "$it=${a.opt(it)}" }
    }

    /** Common spoken names mapped to the label Android shows. */
    private val APP_ALIASES = mapOf(
        "photos" to "Gallery", "pictures" to "Gallery", "photo gallery" to "Gallery",
        "browser" to "Chrome", "internet" to "Chrome", "google chrome" to "Chrome",
        "mail" to "Gmail", "email" to "Gmail", "e-mail" to "Gmail",
        "maps" to "Maps", "google maps" to "Maps",
        "settings" to "Settings", "phone settings" to "Settings",
        "dialer" to "Phone", "calls" to "Phone",
        "messages" to "Messages", "sms" to "Messages", "texts" to "Messages",
        "whatsapp" to "WhatsApp", "insta" to "Instagram", "yt" to "YouTube",
        "play store" to "Play Store", "camera" to "Camera", "calculator" to "Calculator",
        "clock" to "Clock", "calendar" to "Calendar", "files" to "My Files", "my files" to "My Files",
    )
}
