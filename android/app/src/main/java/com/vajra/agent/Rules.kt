package com.vajra.agent

/**
 * How Vajra UNDERSTANDS a command, with no Android code in it, so every rule can be
 * tested on a computer (see src/test). The skill classes (Skills, InApp, Everyday)
 * only carry out the Cmd returned here.
 */
data class Cmd(val kind: String, val args: Map<String, String> = emptyMap()) {
    operator fun get(key: String): String = args[key].orEmpty()
    override fun toString(): String =
        if (args.isEmpty()) kind else kind + args.entries.joinToString(", ", "(", ")") { "${it.key}=${it.value}" }
}

/** What the phone is showing: the home screen or an app (its label), and the hour (0-23). */
data class Ctx(val onHome: Boolean = true, val app: String = "", val hour: Int = 10)

private fun cmd(kind: String, vararg kv: Pair<String, Any?>) =
    Cmd(kind, kv.filter { it.second != null }.associate { it.first to it.second.toString() })

object Rules {

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    // =====================================================================
    // Sessions: taking notes, drawing a diagram (Vajra keeps doing it as you talk)
    // =====================================================================

    fun session(c: String): Cmd? {
        // "take notes", "new note", "start taking notes"
        if (re("^(?:take|start taking|start|make|write|open|create)(?: some| a| new| my)? (?:notes?|new note)(?: down)?$|^(?:new|blank) note$|^note (?:this|it|these) down$|^take notes? for me$").matches(c))
            return cmd("notes_start")
        // "take a list of groceries", "make a shopping list", "note down a list of things to pack"
        re("^(?:take|make|write|start|create|note)(?: down)?(?: a| my| the| new)? (?:list|note|checklist) (?:of|for|called|titled|named|about) (.+)$").matchEntire(c)?.let {
            return cmd("notes_start", "title" to it.groupValues[1].trim(), "list" to c.contains("list", true))
        }
        re("^(?:make|start|create|take|write)(?: down)?(?: a| my| new)? (.+?) (list|checklist|note|notes)$").matchEntire(c)?.let {
            if (it.groupValues[1].split(" ").size <= 3)
                return cmd("notes_start", "title" to it.groupValues[1].trim(), "list" to (it.groupValues[2] != "note" && it.groupValues[2] != "notes"))
        }
        // "draw a sheep", "sketch a house", "can you draw me a cat" (pictures, not diagrams)
        re("^(?:draw|sketch|doodle|paint)(?: me| us)?(?: a| an| the| one| some)? (.+?)(?: (?:in|on|using) (?:excalidraw|chrome|the canvas|here))?$").matchEntire(c)?.let {
            val what = it.groupValues[1].trim()
            if (!re("\\b(?:diagram|flowchart|flow chart|chart|block|map|box|boxes|rectangle|arrow|line|table|graph)s?\\b").containsMatchIn(what) && what.split(" ").size <= 4)
                return cmd("sketch", "what" to what)
        }
        // "start creating a block diagram", "draw a flowchart of the login process", "draw a diagram in excalidraw"
        re("^(?:start |begin )?(?:draw|drawing|create|creating|make|making|build|building|sketch|design)(?: me| out)?(?: a| an| the| one)?(?: simple| quick| basic| new)? ?((?:block|flow|process|architecture|system|network|org|organi[sz]ation|mind) )?(diagram|flowchart|flow chart|chart|map|block diagram)s?(?: (?:in|on|using) excalidraw)?(?:\\s*(?:of|for|showing|about|on|with|that shows|explaining|:)\\s*(.*))?$").matchEntire(c)?.let {
            val kind = it.groupValues[1].trim().ifEmpty { if (it.groupValues[2].startsWith("flow")) "flow" else "block" }
            return cmd("draw_start", "kind" to kind, "about" to it.groupValues[3].trim())
        }
        return null
    }

    /**
     * Boxes and arrows from plain words: "user to login to dashboard", "A -> B -> C",
     * "customer, order, payment and delivery". Null when the words don't list boxes.
     */
    fun diagramChain(text: String): List<String>? {
        val t = text.trim().trim('.')
        if (t.isEmpty()) return null
        val parts = t.split(re("\\s*(?:->|→|=>|,|;)\\s*|\\s+(?:to|then|goes to|leads to|connects to|connected to|flows to|and then|and|se|phir)\\s+"))
            .map { it.trim().trim('.').replace(re("^(?:a|an|the|box(?:es)?|step)\\s+"), "") }
            .filter { it.isNotEmpty() }
        if (parts.size < 2 || parts.any { it.split(" ").size > 5 }) return null
        return parts.map { p -> p.replaceFirstChar { it.uppercase() } }
    }

    // =====================================================================
    // Skills: Google Lens, diagram -> digital copy, WhatsApp / SMS messages
    // =====================================================================

    private val lensPattern = re(
        "\\b(?:google )?lens\\b|^(?:search|look up|find)(?: for)? (?:this|the|what's on (?:the|my) screen)" +
            "(?: (?:photo|image|picture|pic|screen|thing|product|item))?(?: on| with| using| in)? google|" +
            "^what(?:'s| is) (?:this|that)(?: thing| object| plant| flower| product| item)?$|^identify (?:this|that)|^(?:search|scan) (?:this|that) (?:photo|image|picture|thing|product)$"
    )
    private val diagramPattern = re(
        "digital (?:copy|version)|digiti[sz]e|redraw|re-draw|recreate|convert (?:this|the|it).*(?:diagram|chart|flow)|" +
            "(?:diagram|flowchart|flow chart|chart|sketch|drawing).*(?:digital|editable|clean)|" +
            "copy (?:this|the) (?:diagram|chart|flowchart)"
    )

    private const val VERB =
        "(?:(?:write|send|drop|compose|type)(?: a| an)?(?: quick| short)? (?:whatsapp message|text message|sms message|message|msg|text|note|whatsapp|sms)" +
            "(?: to| for)?|message|text|msg|sms|whatsapp|ping|tell|ask|remind|wish)"
    private const val CHANNEL = "(?:whatsapp|sms|text|messages?)"
    private const val JOINER = "(?:about|regarding|re|that|if|whether|saying|to say|to ask|asking|telling|for|to|:|,)"
    private val withChannel = re("^$VERB (.+?) (?:on|via|through|over|by|in) ($CHANNEL)\\b(?:\\s*($JOINER))?\\s*(.*)$")
    private val noChannel = re("^$VERB (.+?)(?:\\s*,\\s*|\\s+)($JOINER)\\s+(.+)$")
    private val keepJoiner = setOf("about", "regarding", "re", "if", "whether", "asking", "to ask")
    private val oneWordName = re("^$VERB ([\\p{L}.']+)[,:]?\\s+(.+)$")
    private val NOT_NAMES = setOf("me", "us", "him", "her", "them", "it", "google", "vajra", "everyone", "someone", "the", "a",
        "call", "video call", "voice call", "this", "that", "my", "all", "everybody")
    /** Things sent that aren't words: photos, files, location... (other skills handle those). */
    /**
     * Words that make "send X" in an open chat a command for Vajra, not a message to type and send (Dec 20 2026: "send the
     * best route from Dapoli..." was cut by a pause and "the best route" was sent into the chat).
     */
    private val COMMAND_LIKE = re("^(?:the |a |my )?(?:best |fastest |shortest )?(?:route|directions|way|location|travel time|eta)\\b|\\b(?:on|in|from) (?:google maps|maps|google|youtube|chrome)\\b|\\bfrom .+ to .+|\\b(?:and then|then)\\b")
    private val NOT_TEXT = re("\\b(?:photo|picture|pic|image|screenshot|file|document|pdf|video|location|contact|voice note|sticker|gif|money|rs|rupees|₹)\\b")
    private val sendTo = re("^(?:send|say|text|write|message|whatsapp) (.+?) to ([\\p{L}.' ]+?)(?: (?:on|via|over|in) ($CHANNEL))?$")
    private val nameFirst = re("^(?:send|drop|shoot) ([\\p{L}.' ]+?) (?:a|an)(?: quick| short)? (?:whatsapp message|text message|sms message|message|msg|text|whatsapp|sms|note)(?: (?:on|via) ($CHANNEL))?(?:\\s*$JOINER)?\\s*(.*)$")
    private val replyTo = re("^reply (?:to )?([\\p{L}.' ]+?)(?: (?:with|saying|that))? (.+)$")
    private val bare = re("^(?:message|text|whatsapp|ping|msg)(?: to)? ([\\p{L}.' ]+?)(?: (?:on|via) ($CHANNEL))?$")

    fun skill(command: String): Cmd? {
        val c = command.trim().trimEnd('.', '!', '?')
        if (lensPattern.containsMatchIn(c)) return cmd("lens")
        if (diagramPattern.containsMatchIn(c)) return cmd("diagram")
        val m = message(c) ?: return null
        // A question you dictated keeps its question mark ("message Aisha saying lunch at 1?" sends "lunch at 1?").
        val what = m["what"]
        return if (command.trim().endsWith("?") && what.isNotBlank() && what != "say hi" && c.endsWith(what)) m.copy(args = m.args + ("what" to "$what?")) else m
    }

    fun message(c0: String): Cmd? {
        var c = c0.trim()
        // "remind me ..." is a reminder, and "whatsapp call andy" a call, not a message.
        if (re("^remind (?:me|us)\\b|^(?:whatsapp|wa) (?:video |voice )?call\\b").containsMatchIn(c)) return null
        // "send a message on whatsapp to mom saying ..." = "send a whatsapp message to mom saying ..." (the channel isn't the name)
        c = c.replace(re("^((?:send|write|drop|compose)(?: a| an)?(?: quick| short)?) (?:message|msg|text|text message) (?:on|via|through|over|by) (whatsapp|sms)(?= to | for )")) {
            "${it.groupValues[1]} ${it.groupValues[2].lowercase()} message"
        }
        // "let mom know I'm on my way" = "tell mom that I'm on my way" ("let me know" is not a message)
        c = c.replace(re("^let ([\\p{L}.' ]+?) know(?: that)?\\s+(.+)$")) { "tell ${it.groupValues[1]} that ${it.groupValues[2]}" }
        // "tell prajwal I'll be late on whatsapp": the app named at the very end is the channel, not part of the name.
        re("^(.+?)\\s+(?:on|via|over|through) (whatsapp|sms)$").matchEntire(c)?.let { m ->
            if (!re("\\b(?:on|via|over|through) (?:whatsapp|sms)\\b").containsMatchIn(m.groupValues[1]))
                message(m.groupValues[1])?.let { r -> return r.copy(args = r.args + ("channel" to channelOf(m.groupValues[2]))) }
        }
        // "send hi to andy", "say good night to mom on whatsapp" (not "send sms to 5554 saying ... add London to world clock")
        if (!re("^(?:send |write )?(?:an? )?(?:sms|text|message|msg|whatsapp)(?: message)? to\\b").containsMatchIn(c)) sendTo.matchEntire(c)?.let {
            val text = it.groupValues[1]
            val name = it.groupValues[2].trim()
            if (!NOT_TEXT.containsMatchIn(text) && name.lowercase() !in NOT_NAMES && name.split(" ").size <= 3 &&
                !re("^(?:a|an|the)? ?(?:message|msg|text|whatsapp|sms)$").matches(text))
                return cmd("message", "name" to name, "channel" to channelOf(it.groupValues[3]), "what" to text.trim())
        }
        // "send andy a message saying hi"
        nameFirst.matchEntire(c)?.let {
            val name = it.groupValues[1].trim()
            if (name.lowercase() !in NOT_NAMES && name.split(" ").size <= 3)
                return cmd("message", "name" to name, "channel" to channelOf(it.groupValues[2]), "what" to it.groupValues[3].trim().ifEmpty { "say hi" })
        }
        // "reply to andy ok"
        replyTo.matchEntire(c)?.let {
            val name = it.groupValues[1].trim()
            if (name.lowercase() !in NOT_NAMES && name.split(" ").size <= 3 && !re("\\b(?:all|email|mail|this|that|comment|review)\\b").containsMatchIn(name))
                return cmd("message", "name" to name, "channel" to "whatsapp", "what" to it.groupValues[2].trim())
        }
        var name: String
        var channel = "whatsapp"
        var what: String
        val m1 = withChannel.matchEntire(c)?.takeIf {
            val n = it.groupValues[1]
            n.split(" ").size <= 4 && !re("\\s($JOINER)\\s").containsMatchIn(" $n ")
        }
        // "tell mom the meeting is moved to 4": "to" inside the message isn't the joiner (a 6-word name is not a name).
        val m2 = if (m1 == null) noChannel.matchEntire(c)?.takeIf { it.groupValues[1].trim().split(" ").size <= 4 } else null
        val m3 = if (m1 == null && m2 == null) oneWordName.matchEntire(c) else null
        when {
            m1 != null -> {
                name = m1.groupValues[1]; channel = m1.groupValues[2].lowercase()
                val j = m1.groupValues[3].lowercase()
                what = if (j in keepJoiner) "$j ${m1.groupValues[4]}" else m1.groupValues[4]
            }
            m2 != null -> {
                name = m2.groupValues[1]
                val j = m2.groupValues[2].lowercase()
                what = if (j in keepJoiner) "$j ${m2.groupValues[3]}" else m2.groupValues[3]
            }
            m3 != null -> { name = m3.groupValues[1]; what = m3.groupValues[2] }
            else -> {
                // "message mom", "text andy" with nothing to say yet: the draft box lets you type it.
                bare.matchEntire(c)?.let {
                    val name = it.groupValues[1].trim()
                    if (name.lowercase() !in NOT_NAMES && name.split(" ").size <= 3)
                                return cmd("message", "name" to name, "channel" to channelOf(it.groupValues[2]), "what" to "say hi")
                }
                return null
            }
        }
        if (channel.startsWith("message") || channel == "text") channel = "sms"
        if (re("^(?:sms|send (?:an? )?sms)\\b").containsMatchIn(c)) channel = "sms"
        name = name.removePrefix("to ").trim().trim(',')
        if (name.lowercase() in NOT_NAMES || name.split(" ").size > 4 || re("^(?:me|us)\\b").containsMatchIn(name)) return null
        if (NOT_TEXT.containsMatchIn(what) && re("^(?:send|share|forward)").containsMatchIn(c)) return null
        re("\\s+(?:on|via|over) ($CHANNEL)$").find(what)?.let {
            channel = if (it.groupValues[1].lowercase() == "whatsapp") "whatsapp" else "sms"
            what = what.removeRange(it.range)
        }
        what = what.replace(re("^(?:says|said|saying|reads)\\s+"), "")
        // "message prajwal and tell him I'll be late": the words after "and tell him" are the message, not the instruction.
        val told = re("^(?:and )?(?:tell|let) (?:him|her|them)(?: know)?(?: that)?\\s+|^and (?:say|write)(?: that)?\\s+|^and ask (?:him|her|them)\\s+(?=if |whether )|^telling (?:him|her|them)(?: that)?\\s+")
        val strippedTold = told.containsMatchIn(what)
        if (strippedTold) what = what.replace(told, "")
        // A phone number with no app named gets a text message (it may not be on WhatsApp).
        if (re("^\\+?[\\d ]{3,17}$").matches(name.trim()) && !re("\\bwhats ?app\\b").containsMatchIn(c)) channel = "sms"
        if (what.isBlank()) what = "say hi"
        // "message harshad prabhu" reads like name "harshad" + text "prabhu": let the phone
        // check the contacts for "harshad prabhu" first (name2 / what2).
        val alt = if (m3 != null && !strippedTold) what.trim().split(" ", limit = 2) else null
        return cmd("message", "name" to name, "channel" to channel, "what" to what.trim(),
            "name2" to alt?.let { "$name ${it[0]}" }, "what2" to alt?.let { it.getOrNull(1) ?: "say hi" })
    }

    /**
     * True when "X and Y" is two commands that are each understood on their own, so the whole
     * sentence must not be read as one ("set an alarm for 7 and turn on silent mode").
     * "add milk and eggs to my list" or "tell andy to buy milk and eggs" stay whole.
     */
    fun splitIsBetter(full: String, ctx: Ctx): Boolean {
        val parts = Intents.clauses(full)
        if (parts.size < 2) return false
        if (inApp(full, ctx)?.kind == "type_send") return false // "type hi and send" is one thing
        var c = ctx
        return parts.all { p ->
            val ok = skill(p) != null || inApp(p, c) != null || everyday(p, c) != null || Intents.parse(p) != null ||
                // "..., then open the clock and add Paris to world clock": a new command after "then"/"after that"/"also"
                // (not a plain "and", which is often inside a message: "tell mom to buy milk and eggs").
                (p !== parts[0] && p.trim().split(" ").size >= 3 && STRONG.containsMatchIn(p) && (re("(?:\\bthen|\\bafter that|\\balso|,)\\s+" + Regex.escape(p)).containsMatchIn(full) ||
                    // after a plain "and", only when the part before it isn't a message (whose words may contain "and")
                    skill(parts[parts.indexOf(p) - 1])?.kind != "message"))
            Intents.parse(p)?.let { a -> if (a.optString("type") == "open") c = Ctx(false, a.optString("name"), ctx.hour) }
            ok
        }
    }

    private val STRONG = re("^(?:open|launch|start|set|turn|switch|enable|disable|search|google|find|show|navigate|play|add|create|make|take|tell me|what(?:'s| is)|how (?:much|many|far|long)|visit|go to|directions|mute|unmute|volume|brightness|call|send|text|wake|remind|read|check)\\b")

    /** "tap the add to cart button" / "add to cart" -> "add to cart"; null if it doesn't look like a button. */
    fun buttonName(c: String): String? {
        val verb = Regex("^(?:tap|click|press|hit|select|choose|open|go to)(?: on)?(?: the)? ")
        var l = c.lowercase().trim()
        if (verb.containsMatchIn(l)) l = l.replace(verb, "").replace(Regex(" (?:button|tab|icon|option|link)$"), "")
        l = l
            .replace(Regex("^(?:the|this|that) "), "").trim()
        if (l.isEmpty() || l.split(" ").size > 4 || re("^(?:it|this|that|here|there|something|anything)$").matches(l)) return null
        return l
    }

    private fun channelOf(word: String): String =
        if (word.isBlank() || word.equals("whatsapp", true)) "whatsapp" else "sms"

    // =====================================================================
    // In-app: actions inside the app on screen
    // =====================================================================

    /** What people say -> the button labels apps actually use. */
    val SYNONYMS = mapOf(
        "continue" to listOf("continue", "next", "proceed", "go", "ok", "done", "submit"),
        "next" to listOf("next", "continue", "proceed"),
        "proceed" to listOf("proceed", "continue", "next"),
        "submit" to listOf("submit", "done", "send", "continue"),
        "login" to listOf("log in", "login", "sign in", "signin", "continue"),
        "log in" to listOf("log in", "login", "sign in", "signin", "continue"),
        "sign in" to listOf("sign in", "log in", "login", "continue"),
        "sign up" to listOf("sign up", "register", "create account"),
        "ok" to listOf("ok", "okay", "got it", "done", "continue"),
        "okay" to listOf("ok", "okay", "got it", "done"),
        "accept" to listOf("accept", "agree", "i agree", "allow", "ok"),
        "agree" to listOf("agree", "i agree", "accept"),
        "allow" to listOf("allow", "while using the app", "only this time", "ok"),
        "skip" to listOf("skip", "not now", "later", "no thanks", "maybe later"),
        "close" to listOf("close", "dismiss", "cancel", "not now"),
        "cancel" to listOf("cancel", "close", "dismiss"),
        "verify" to listOf("verify", "submit", "continue"),
        "get otp" to listOf("get otp", "send otp", "request otp", "continue"),
        "resend" to listOf("resend", "resend otp", "send again"),
    )
    private val MUSIC_APPS = re("youtube|spotify|music|saavn|gaana|wynk|soundcloud|amazon\\.mp3")

    fun inApp(c: String, ctx: Ctx): Cmd? {
        // Typing and "tap X" work anywhere: the home screen, pop-ups, dialogs.
        if (ctx.onHome) return typing(c) ?: tapCmd(c)
        val app = ctx.app

        // Android's "Open with" picker: "chrome" / "open with chrome" picks that app.
        if (app == "Open with") re("^(?:open (?:it )?(?:with|in) |use |with |in )?(?:the )?(.+?)(?: app| browser)?$").matchEntire(c)?.let {
            if (it.groupValues[1].split(" ").size <= 3) return cmd("pick_app", "name" to it.groupValues[1])
        }

        if (re("\\b(?:password|passcode|pass code|pin|otp|cvv|upi pin)\\b").containsMatchIn(c) &&
            re("^(?:type|enter|fill|put|write|input|use|my)\\b|\\b(?:type|enter|fill) (?:in )?(?:my |the )?(?:password|passcode|pin|otp)").containsMatchIn(c)
        ) return cmd("secret_field", "code" to re("otp|code").containsMatchIn(c))

        if (re("^(?:log ?in|sign ?in|login)(?: (?:now|to (?:my )?(?:account|app)))?$").matches(c)) return cmd("login")

        // Camera app: "click", "capture", "switch camera", "stop recording"
        if (re("camera").containsMatchIn(app)) {
            if (re("^(?:click|capture|shoot|snap|cheese|take(?: it)?|click it|click now|take one)$").matches(c)) return cmd("shutter", "video" to false)
            if (re("^(?:stop|stop recording|stop the video|end recording|finish recording)$").matches(c)) return cmd("shutter", "video" to true)
            if (re("^(?:switch|flip|change|rotate)(?: the)? camera$|^(?:front|back|rear|selfie) camera$|^(?:switch|go) to (?:the )?(?:front|back|rear|selfie)(?: camera)?$").matches(c))
                return cmd("tap", "names" to "switch camera|flip camera|switch to front camera|switch to rear camera|switch to back camera|front|selfie", "what" to "switch camera", "strict" to false)
        }

        // In a chat: "call him", "video call her" -> the call buttons in the app
        re("^(?:(video|voice|audio) )?call (?:him|her|them|this person|back)$").matchEntire(c)?.let {
            val video = it.groupValues[1].equals("video", true)
            return cmd("tap", "names" to if (video) "video call" else "voice call|audio call|call", "what" to if (video) "video call" else "call", "strict" to false)
        }

        // Messaging apps: "send hi", "reply ok", "type hi and send"
        if (re("whatsapp|telegram|messages|messenger|signal|instagram|teams|slack|chat").containsMatchIn(app)) {
            re("^(?:send|reply|reply with|say|write back|respond)(?: with)? (.+)$").matchEntire(c)?.let {
                val t = it.groupValues[1].trim().trim('"')
                if (!NOT_TEXT.containsMatchIn(t) && !re("^(?:it|this|that|message|a message)$").matches(t) && !COMMAND_LIKE.containsMatchIn(t))
                    return cmd("type_send", "text" to t)
            }
        }
        re("^(?:type|write) (.+?) and (?:send|send it|press send|hit send|press enter)$").matchEntire(c)?.let {
            return cmd("type_send", "text" to it.groupValues[1].trim().trim('"'))
        }

        // "like this video", "subscribe", "skip ad", "share this": common buttons by what people call them
        re("^(?:like|heart|upvote)(?: (?:this|the|it|that))?(?: video| post| photo| reel| song| one)?$").matchEntire(c)?.let {
            return cmd("tap", "names" to "like|like this video|i like this", "what" to "like", "strict" to false)
        }
        if (re("^(?:subscribe|subscribe (?:to )?(?:this|the) channel|follow(?: (?:him|her|them|this (?:account|page|person)))?)$").matches(c))
            return cmd("tap", "names" to if (c.startsWith("f", true)) "follow" else "subscribe", "what" to c, "strict" to false)
        if (re("^skip(?: the)? ads?$|^skip(?: this)? ad$").matches(c))
            return cmd("tap", "names" to "skip ad|skip ads|skip", "what" to "skip ad", "strict" to false)
        if (re("^(?:share|share (?:this|it|that)(?: video| post| photo| link| reel)?)$").matches(c))
            return cmd("tap", "names" to "share", "what" to "share", "strict" to false)
        if (re("^(?:close|shut)(?: this| the| that| current)? tab$").matches(c))
            return cmd("tap", "names" to "close tab|close", "what" to "close tab", "strict" to false)
        if (re("^(?:refresh|reload)(?: (?:the|this) page| it)?$").matches(c))
            return cmd("tap", "names" to "refresh|reload|refresh page|reload page", "what" to "refresh", "strict" to true)
        if (re("^(?:full ?screen|go full ?screen|make it full ?screen|maximi[sz]e(?: the)? video)$").matches(c))
            return cmd("tap", "names" to "full screen|enter full screen|fullscreen", "what" to "full screen", "strict" to false)

        // "open the first photo", "play the second video"
        re("^(?:open|play|tap|click|watch|show|select)(?: on)? (?:the )?(first|1st|second|2nd|third|3rd|fourth|4th|fifth|5th|top|last)(?: one)?(?: (?:video|song|result|item|post|photo|picture|reel|track|clip|link|option|chat|message|email|mail|product|search result))?$").matchEntire(c)?.let {
            val n = when (it.groupValues[1].lowercase()) {
                "second", "2nd" -> 1; "third", "3rd" -> 2; "fourth", "4th" -> 3; "fifth", "5th" -> 4; else -> 0
            }
            return cmd("play_nth", "n" to n)
        }

        tapCmd(c)?.let { return it }

        if (re("^(?:continue|proceed|submit|accept|agree|allow|skip|verify|get otp|resend|sign up|ok|okay|next|done|" +
                "yes|no|cancel|close|dismiss|deny|don't allow|not now|later|maybe later|retry|try again|save|apply|confirm|got it|send)$").matches(c))
            return cmd("button", "names" to (SYNONYMS[c.lowercase()] ?: BUTTON_WORDS[c.lowercase()] ?: listOf(c.lowercase())).joinToString("|"))

        if (re("^play (?:any|a|some|the first|first|the top|top|random|one|the latest|latest)? ?(?:video|song|track|clip|reel|episode|music)s?$|^play something$|^play (?:it|this|that)$|^play (?:the|this|that) (?:video|song|track|clip|reel|episode)$").matches(c))
            return cmd("play_first")

        re("^play (.+)$").matchEntire(c)?.let {
            if (!MUSIC_APPS.containsMatchIn(app)) return@let
            if (re("\\b(?:game|games|online|on chrome|in chrome)\\b").containsMatchIn(c)) return@let
            val q = it.groupValues[1].replace(re("\\s+(?:on|in) (?:youtube|spotify|yt music|youtube music)$"), "")
            return cmd("play_search", "q" to q)
        }

        re("^(?:search|look up|find)(?: for)? (.+?)(?: (?:here|in (?:this|the) app|in ${Regex.escape(app)}))?$").matchEntire(c)?.let {
            if (re(" (?:on|in) (?:google|amazon|flipkart|wikipedia|the web|maps)$|google lens|\\blens\\b|this (?:photo|image|screen)").containsMatchIn(c)) return null
            // "search youtube for X" names another app: open that app and search there instead.
            re("^(?:on |in )?(?:the )?([a-z][a-z ]{1,20}?)(?: app)? for ").find(it.groupValues[1])?.let { m ->
                if (Intents.KNOWN_APPS.any { k -> k.equals(m.groupValues[1].trim(), true) }) return null
            }
            return cmd("app_search", "q" to it.groupValues[1])
        }

        re("^my (email|e-mail|email address|username|user name|user id|login id|phone number|phone|mobile number|mobile|number|name|full name|pincode|pin code) is (.+)$").matchEntire(c)?.let {
            return fillCmd(it.groupValues[1], it.groupValues[2])
        }
        re("^(?:type|write|enter|fill in|fill|put)(?: in)? (?:my |the )?(email|e-mail|email address|username|user name|user id|login id|phone number|phone|mobile number|mobile|number|name|full name|first name|last name|address|city|pincode|pin code)(?: (?:as|is|with|:))? (.+)$")
            .matchEntire(c)?.let { return fillCmd(it.groupValues[1], it.groupValues[2]) }

        return typing(c)
    }

    /** "tap continue", "click on cancel", "press the like button". */
    private fun tapCmd(c: String): Cmd? {
        re("^(?:tap|click|press|hit|select|choose|touch|push)(?: on)?(?: the)? (.+?)(?: button| tab| icon| link| option| menu)?$").matchEntire(c)?.let {
            val what = it.groupValues[1].trim().lowercase()
            // "select this message" / "select that photo": on a thing (not a button) select = long press; the agent does it.
            if (re("^(?:select|choose)\\b").containsMatchIn(c) && re("^(?:this|that|these|those|it)\\b").containsMatchIn(what)) return null
            // "click a pic" / "click a selfie" is the camera, not a button.
            if (re("^(?:a |an |my |one )?(?:photo|picture|pic|selfie|snap|shot|photograph)s?$").matches(what)) return null
            if (re("\\b(?:first|second|third|last|top)\\b").containsMatchIn(what) && re("video|song|result|item|post|photo|reel").containsMatchIn(what))
                return cmd("play_first")
            val names = SYNONYMS[what] ?: listOf(what)
            return cmd("tap", "names" to names.joinToString("|"), "what" to what, "strict" to (names.size == 1))
        }
        return null
    }

    /** "type hello", "write good morning in the search box", "type pizza and search". */
    private fun typing(c: String): Cmd? {
        re("^(?:type|write|enter|input|dictate)(?: in| out)? (.+?) and (?:search|press enter|hit enter|go|submit)$").matchEntire(c)?.let {
            return cmd("type", "text" to it.groupValues[1].trim().trim('"'), "box" to "", "enter" to true)
        }
        re("^(?:type|write|enter|input|dictate)(?: in| out)? (.+?)(?: (?:in|into|on) (?:the |this )?(.+?)(?: box| field| bar)?)?$").matchEntire(c)?.let {
            val text = it.groupValues[1].trim().trim('"')
            // "type in the search box" (no words to type) is not typing "in the search box".
            if (re("^(?:the |this |a )?(?:search|text|message|chat)?(?: box| field| bar)?$").matches(text)) return null
            return cmd("type", "text" to text, "box" to it.groupValues[2])
        }
        return null
    }

    /** A general question for the model / web ("what does EMI mean"), not an action on the phone. */
    fun isQuestion(c: String): Boolean =
        re("^(?:what|who|whom|whose|when|where|why|how|which|is|are|was|were|can|could|does|do|did|should|would|will|tell me|explain|define|meaning of)\\b").containsMatchIn(c) &&
            !re("\\b(?:screen|this page|this app|my phone|open|tap|click|turn on|turn off|setting)\\b").containsMatchIn(c) &&
            // Hinglish "is photo ko select karo" = "select this photo": "is" here is "this", not a yes/no question.
            !re("\\b(?:ko|karo|kar do|kardo|dabao|daba do|mita do|le jao|kholo|bhejo|likho|hatao|hata do)$").containsMatchIn(c)

    /** Questions that need live facts (news, prices, weather) go to a web search. */
    fun isLiveQuestion(c: String): Boolean =
        re("\\b(?:today|tonight|now|current|latest|news|score|price|rate|weather|stock|share price|match|live|2026|this week|yesterday)\\b").containsMatchIn(c)

    private val BUTTON_WORDS = mapOf(
        "yes" to listOf("yes", "ok", "allow", "confirm", "continue"),
        "no" to listOf("no", "no thanks", "not now", "cancel", "deny"),
        "deny" to listOf("deny", "don't allow", "dont allow", "no"),
        "don't allow" to listOf("don't allow", "dont allow", "deny"),
        "not now" to listOf("not now", "later", "maybe later", "skip", "no thanks"),
        "later" to listOf("later", "maybe later", "not now", "remind me later"),
        "maybe later" to listOf("maybe later", "later", "not now"),
        "dismiss" to listOf("dismiss", "close", "ok", "got it"),
        "got it" to listOf("got it", "ok", "okay", "dismiss"),
        "retry" to listOf("retry", "try again", "reload"),
        "try again" to listOf("try again", "retry", "reload"),
        "save" to listOf("save", "done", "ok"),
        "apply" to listOf("apply", "done", "ok"),
        "confirm" to listOf("confirm", "ok", "yes", "continue"),
        "send" to listOf("send", "send message"),
    )

    private fun fillCmd(field0: String, value: String): Cmd {
        val field = field0.lowercase()
        val hint = when {
            field.startsWith("e") -> "e-?mail"
            field.contains("user") || field.contains("login") -> "user|login|e-?mail|phone|mobile"
            field.contains("phone") || field.contains("mobile") || field == "number" -> "phone|mobile|number"
            field.contains("pin") -> "pin ?code|postal|zip"
            else -> Regex.escape(field.substringBefore(" "))
        }
        return cmd("fill", "field" to field, "hint" to hint, "value" to value.trim())
    }

    // =====================================================================
    // Everyday: instant Android features
    // =====================================================================

    fun everyday(c: String, ctx: Ctx = Ctx()): Cmd? =
        timeDateBattery(c) ?: maths(c) ?: torch(c) ?: brightness(c) ?: volumeAndSound(c) ?: media(c) ?: reminders(c, ctx) ?: alarmsTimersReminders(c, ctx) ?:
        calls(c, ctx) ?: email(c) ?: calendar(c) ?: contacts(c) ?: notesAndLists(c) ?: notifications(c) ?: readScreen(c) ?:
        sharePhoto(c) ?: camera(c) ?: maps(c) ?: searches(c) ?: settingsAndToggles(c) ?: displayExtras(c) ?: deviceActions(c)

    private fun timeDateBattery(c: String): Cmd? {
        if (re("^(?:what(?:'s| is) the )?(?:current )?time(?: is it)?(?: now| right now)?\\??$|^what time is it|^(?:tell me|say|check) the time$|^time (?:please|now|batao)$|^(?:do you know )?what time").containsMatchIn(c)) return cmd("time")
        if (re("^(?:what(?:'s| is) )?(?:today'?s? )?(?:the )?(?:date|day)(?: today)?$|^what day is (?:it|today)|^which day is (?:it|today)(?: today)?\\??$|^what(?:'s| is) the day today").containsMatchIn(c)) return cmd("date")
        if (re("^(?:is (?:my |the )?phone charging|am i charging|how much (?:charge|charging)(?: is)?(?: left| remaining)?|charge kitna hai)\\??$").matches(c)) return cmd("battery")
        if (re("\\bbattery\\b").containsMatchIn(c) && re("^(?:how much|how's|how is|what(?:'s| is)|check|show|tell me|battery|is my|my battery|is the)").containsMatchIn(c) &&
            !re("\\b(?:saver|saving|settings|mode)\\b").containsMatchIn(c)) return cmd("battery")
        return null
    }

    private fun maths(c: String): Cmd? = Calc.fromSpeech(c)?.let { cmd("calc", "value" to Calc.format(it)) }

    private fun torch(c: String): Cmd? {
        val m = re("^(?:turn |switch |put )?(on|off)?\\s*(?:the |my )?(?:flash ?light|torch|flash|lights?|phone light|camera light)\\s*(on|off)?(?: please)?$").matchEntire(c) ?: return null
        if (m.groupValues[1].isEmpty() && m.groupValues[2].isEmpty() && re("lights?$").containsMatchIn(c) && !re("^(?:turn|switch)").containsMatchIn(c)) return null
        val on = (m.groupValues[1].ifEmpty { m.groupValues[2] }).ifEmpty { "on" } == "on"
        return cmd("torch", "on" to on)
    }

    private fun brightness(c: String): Cmd? {
        re("^(?:make|set|turn|put) (?:the )?(?:screen|display|phone)(?: brightness)? (?:to |at )?(\\d{1,3}) ?(?:%|percent)(?: bright(?:ness)?)?$").matchEntire(c)?.let {
            return cmd("brightness", "pct" to it.groupValues[1].toInt().coerceIn(0, 100))
        }
        if (!re("\\b(?:brightness|brighter|dimmer|dim|brightest)\\b").containsMatchIn(c)) return null
        re("^(?:set |change |turn |make )?(?:the )?(?:screen )?brightness(?: to)? (\\d{1,3})\\s*(?:%|percent)?$").matchEntire(c)?.let {
            return cmd("brightness", "pct" to it.groupValues[1].toInt().coerceIn(0, 100))
        }
        return when {
            re("^(?:max(?:imum)?|full|highest) brightness$|^brightness (?:to )?(?:max(?:imum)?|full|100)$|^brightest$").matches(c) -> cmd("brightness", "pct" to 100)
            re("^(?:min(?:imum)?|lowest|least) brightness$|^brightness (?:to )?(?:min(?:imum)?|lowest|zero|0)$").matches(c) -> cmd("brightness", "pct" to 5)
            re("^(?:increase|raise|turn up|boost|more|up)(?: the)?(?: screen)? brightness|^brightness (?:up|higher|more|increase)|^(?:make )?(?:the )?(?:screen |it )?brighter|^too dark$").containsMatchIn(c) -> cmd("brightness", "step" to "up")
            re("^(?:decrease|reduce|lower|turn down|less|down|dim)(?: the)?(?: screen)?(?: brightness)?$|^brightness (?:down|lower|less|decrease)|^(?:make )?(?:the )?(?:screen |it )?(?:dimmer|darker)|^too bright$|^dim (?:the )?screen$").containsMatchIn(c) -> cmd("brightness", "step" to "down")
            re("^(?:the )?(?:screen )?brightness (?:low|lower|kam)$").matches(c) -> cmd("brightness", "step" to "down")
            re("^(?:the )?(?:screen )?brightness (?:high|higher|zyada)$").matches(c) -> cmd("brightness", "step" to "up")
            re("^(?:open |show )?(?:the )?brightness(?: settings| slider)?$").matches(c) -> cmd("brightness", "step" to "show")
            else -> null
        }
    }

    private fun volumeAndSound(c: String): Cmd? {
        re("^(?:set |change |turn )?(?:the )?(?:volume|sound)(?: to)? (\\d{1,3})\\s*(?:%|percent)?$").matchEntire(c)?.let {
            return cmd("volume_set", "pct" to it.groupValues[1].toInt().coerceIn(0, 100))
        }
        if (re("^(?:max(?:imum)? volume|volume (?:to )?(?:max(?:imum)?|full|100)|full volume|(?:increase|turn up|raise)(?: the)? volume to (?:max(?:imum)?|full|100))$").matches(c)) return cmd("volume_max")
        when {
            re("^(?:turn |make it |make the )?(?:the )?(?:volume|sound|music|audio) (?:up|louder|higher)|^(?:make it |a bit |little )?louder$|^(?:increase|raise|boost|pump up|turn up)(?: the)? (?:volume|sound|music)|^volume (?:up|badhao|high|increase)|^(?:i can'?t|can'?t) hear").containsMatchIn(c) -> return cmd("volume_up")
            re("^(?:turn |make it |make the )?(?:the )?(?:volume|sound|music|audio) (?:down|lower|softer)|^(?:make it |a bit |little )?(?:quieter|softer|less loud)$|^(?:decrease|reduce|lower|turn down)(?: the)? (?:volume|sound|music)|^volume (?:down|kam|low|decrease)|^too loud$").containsMatchIn(c) -> return cmd("volume_down")
            re("^(?:max(?:imum)? volume|volume (?:to )?max(?:imum)?|full volume)$").matches(c) -> return cmd("volume_max")
            re("^(?:mute|mute (?:the |this |it|that)?(?:volume|sound|media|video)?|unmute|unmute (?:the |this |it)?(?:volume|sound|video)?)$").matches(c) ->
                return cmd(if (c.lowercase().startsWith("un")) "unmute" else "mute")
        }
        return when {
            re("^(?:put (?:the )?phone on |set (?:the )?phone to |turn on |switch to )?(?:vibrat(?:e|ion))(?: mode)?$|^phone on vibrate$").matches(c) -> cmd("ringer", "mode" to "vibrate")
            re("^(?:put (?:the )?phone on |set (?:the )?phone to |turn on |switch to )?silent(?: mode)?$|^silence (?:my |the )?phone$").matches(c) -> cmd("ringer", "mode" to "silent")
            re("^(?:turn off silent(?: mode)?|ring(?:er)? mode|normal (?:sound|mode)|turn (?:the )?ringer on|unsilence(?: phone)?)$").matches(c) -> cmd("ringer", "mode" to "normal")
            else -> null
        }
    }

    private fun media(c: String): Cmd? {
        when {
            re("^(?:pause|stop)(?: the| this| it| that)?(?: music| song| video| playback| audio)?$|^(?:pause|stop) (?:it|this|that)$|^ruko$").matches(c) -> return cmd("media_key", "key" to "pause")
            re("^(?:play|resume|continue|unpause)(?: the)?(?: music| song| video| playback)?$|^(?:play|start|put on) (?:some |any |a |the )?(?:music|songs?|something|tunes)$").matches(c) -> return cmd("media_key", "key" to "play")
            // "play a video" with no title means: carry on with what you were watching, not "search for video".
            re("^(?:play|start|put on|resume|continue)(?: (?:a|any|some|the|my|this|that|that same|the same|it))? ?(?:videos?|songs?|music|tracks?|clips?|movies?|episodes?|podcasts?|reels?|shows?)(?: (?:again|now|please))?$|^(?:play|resume) (?:it|that|this)(?: again)?$|^chalao$|^chala do$").matches(c) -> return cmd("media_key", "key" to "play")
            re("^(?:next|skip)(?: (?:song|track|video|one))?$|^skip (?:this|it)(?: song)?$|^play (?:the )?next(?: (?:song|track|one|video))?$|^agla(?: gaana)?$").matches(c) -> return cmd("media_key", "key" to "next")
            re("^(?:previous|last|go back a|play (?:the )?previous)(?: song| track| video)$|^previous$").matches(c) -> return cmd("media_key", "key" to "previous")
        }
        re("^play (.+?)(?: (?:on|in) (youtube|spotify|youtube music|yt music|jiosaavn|saavn|gaana|wynk))?$").matchEntire(c)?.let {
            val named = it.groupValues[2].isNotEmpty()
            if (!named && re("\\b(?:game|games|chess|ludo|puzzle|online|chrome|browser|website|level|2048|sudoku|tetris|snake|wordle|solitaire|minesweeper|crossword|tic ?tac ?toe|candy crush|subway surfers?|temple run|pubg|bgmi|free ?fire|carrom|uno|for me|and win|and solve|it for me)\\b|\\b(?:on|in) (?!youtube|spotify|yt|jio|saavn|gaana|wynk)\\w+$")
                    .containsMatchIn(it.groupValues[1] + " " + it.groupValues[0].substringAfter(it.groupValues[1])))
                return null
            val what = (if (it.groupValues[2].equals("youtube", true)) it.groupValues[1] else it.groupValues[1].replace(re("\\b(?:song|songs|music|gaane|gana)$"), ""))
                .replace(re("^(?:some|any|a few|few|a|the) "), "").trim().ifEmpty { it.groupValues[1] }
            val where = it.groupValues[2].lowercase()
            if (re("^(?:the )?(?:first|second|third|1st|2nd|3rd|last|top|next|previous)\\b").containsMatchIn(what)) return null
            if (where in setOf("jiosaavn", "saavn", "gaana", "wynk")) return cmd("open_and_play", "app" to where, "q" to what)
            return cmd("play_media", "what" to what, "where" to where.ifEmpty { "youtube" })
        }
        return null
    }

    /**
     * "remind me to call mom at 6", "remind me in 20 minutes to check the oven",
     * "remind me tomorrow at 9 to pay rent", "remind me about the meeting at 4".
     */
    private fun reminders(c: String, ctx: Ctx): Cmd? {
        val m = re("^(?:remind me|set a reminder|create a reminder|add a reminder|reminder|don't let me forget|make sure i)(?: (?:to|that|about|for)\\b)?\\s*(.*)$").matchEntire(c) ?: return null
        var rest = " " + m.groupValues[1] + " "
        // When
        val durRe = re("\\s(?:in|after) ((?:\\d+|an?|one|two|three|four|five|ten|fifteen|twenty|thirty|forty five|half an?)(?: and a half)?\\s*(?:hours?|hrs?|minutes?|mins?|seconds?|secs?|hour)(?: and \\d+ (?:minutes?|mins?))?)\\b")
        val dayRe = re("\\s(?:on )?(?:tomorrow|day after tomorrow|(?:on |this |next )?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)|tonight|this evening|in the morning|tomorrow morning|tomorrow evening)\\b")
        val timeRe = re("\\s(?:at|by|around) (\\d{1,2}(?:[:.]\\d{2})?\\s*(?:am|pm|a\\.m\\.|p\\.m\\.)?|noon|midnight)|\\s(\\d{1,2}(?:[:.]\\d{2})?\\s*(?:am|pm))\\b")
        val dur = durRe.find(rest)
        val day = dayRe.find(rest)
        val time = timeRe.find(rest)
        val what = rest.let { var t = it
            listOfNotNull(dur, day, time).sortedByDescending { x -> x.range.first }.forEach { x -> t = t.removeRange(x.range) }
            t }.replace(Regex("^\\s*(?:to|that|about|for)\\s+"), "").replace(Regex("\\s+"), " ").trim().trim(',', '.')
            .ifEmpty { "Reminder" }
        if (dur != null) {
            val secs = Lang.durationSeconds(dur.groupValues[1]) ?: return null
            return cmd("timer", "seconds" to secs, "label" to what)
        }
        if (day != null && !re("tonight|this evening").containsMatchIn(day.value)) {
            return cmd("calendar_add", "title" to "Reminder: $what", "reminder" to true)
        }
        if (time != null) {
            val spoken = (time.groupValues[1].ifEmpty { time.groupValues[2] }) + (if (day != null) " tonight" else "")
            val (h, mm) = Lang.clockTime("at $spoken", ctx.hour) ?: return null
            return cmd("alarm", "hour" to h, "minute" to mm, "label" to what)
        }
        return cmd("ask", "question" to "When should I remind you to $what? (say \"in 20 minutes\", \"at 6 pm\" or \"tomorrow at 9\")")
    }

    private fun alarmsTimersReminders(c: String, ctx: Ctx): Cmd? {
        if (re("^(?:stop|cancel|end|dismiss|turn off|delete)(?: the| my)? timers?$|^(?:show|open|check)(?: the| my)? timers?$").matches(c)) return cmd("timers_show")
        // "wake me up in 30 minutes", "alarm in 10 minutes": that's a timer.
        if (re("\\b(?:alarm|wake me(?: up)?)\\b.*\\b(?:in|after) \\S+ (?:hours?|minutes?|seconds?)\\b").containsMatchIn(c))
            Lang.durationSeconds(c)?.let { return cmd("timer", "seconds" to it, "label" to "Wake up") }
        val remindIn = re("^remind me in (.+?)(?: to | that | about )(.+)$").matchEntire(c)
        if (remindIn != null || re("\\btimer\\b").containsMatchIn(c)) {
            val dur = Lang.durationSeconds(remindIn?.groupValues?.get(1) ?: c) ?: return null
            return cmd("timer", "seconds" to dur, "label" to (remindIn?.groupValues?.get(2)?.trim() ?: ""))
        }
        val remindAt = re("^remind me (?:at|by) (.+?)(?: to | that | about )(.+)$").matchEntire(c)
        if (remindAt != null || re("\\b(?:alarms?|wake me(?: up)?)\\b").containsMatchIn(c)) {
            if (re("\\b(?:cancel|delete|remove|turn off|stop|dismiss)\\b").containsMatchIn(c)) return cmd("alarms_show", "cancel" to true)
            if (re("\\b(?:show|list|what|open|see|check|my alarms|all alarms)\\b").containsMatchIn(c) || re("^alarms?$").matches(c)) return cmd("alarms_show")
            val (h, m) = Lang.clockTime(remindAt?.groupValues?.get(1) ?: c, ctx.hour)
                ?: return if (re("^(?:set|add|create|put|keep|make)?(?: an?| the| my)? ?(?:alarm|wake me(?: up)?)$").matches(c))
                    cmd("ask", "question" to "What time should the alarm be?") else null
            // "... called gym", "... named gym", "... labelled gym", "... for gym"
            val named = re("\\b(?:called|named|labell?ed|label(?:led)? it|with (?:the )?label|titled|for)\\s+[\"']?([a-z][\\w ]{0,30}?)[\"']?$").find(c)
                ?.groupValues?.get(1)?.trim()?.takeIf { !re("^(?:tomorrow|today|tonight|morning|evening|\\d)").containsMatchIn(it) }
            return cmd("alarm", "hour" to h, "minute" to m, "label" to (remindAt?.groupValues?.get(2)?.trim() ?: named ?: ""))
        }
        return null
    }

    private fun calls(c: String, ctx: Ctx = Ctx()): Cmd? {
        val m = re("^(?:(whatsapp|wa) )?(?:call|phone|ring|dial|video call|voice call|audio call|make a call to|give a call to|give (.+?) a (?:call|ring))(?: up)?(?: (.+?))?(?: (?:on|via|over) (whatsapp|phone|mobile|sim|normal call)(?: video(?: call)?)?)?(?: on speaker)?$").matchEntire(c)
            ?: return null
        val who = m.groupValues[2].ifEmpty { m.groupValues[3] }.removePrefix("to ").trim().replace(re("^my "), "")
        if (who.isEmpty() || who.lowercase() in setOf("me", "back", "it", "a cab", "an uber", "an ola", "him", "her", "them", "this person", "this number", "someone", "a taxi", "an auto")) return null
        val video = re("\\bvideo call\\b|whatsapp video\\b").containsMatchIn(c)
        // In WhatsApp, "call mom" means a WhatsApp call.
        val wa = m.groupValues[1].isNotEmpty() || m.groupValues[4].equals("whatsapp", true) || video ||
            (!ctx.onHome && ctx.app.contains("whatsapp", true) && m.groupValues[4].isEmpty())
        return cmd("call", "who" to who, "video" to video, "whatsapp" to wa)
    }

    private fun email(c: String): Cmd? {
        val m = re("^(?:send |write |compose |draft )?(?:an? )?(?:e-?mail|mail)(?: to)? (.+?)(?: (?:about|regarding|saying|that|asking) (.+))?$").matchEntire(c)
            ?: re("^e-?mail (.+?) (?:about|regarding|saying|that|asking) (.+)$").matchEntire(c) ?: return null
        return cmd("email", "who" to m.groupValues[1].trim(), "topic" to m.groupValues.getOrNull(2)?.trim().orEmpty())
    }

    private fun calendar(c: String): Cmd? {
        // "create a note that the meeting is at 5" is a note, not an event.
        if (re("^(?:add|create|write|save|make|put|take) (?:a |an )?(?:new |quick )?note\\b|^note\\b").containsMatchIn(c)) return null
        if (re("\\b(?:calendar|schedule|agenda|meetings?|events?|appointments?)\\b").containsMatchIn(c) &&
            re("^(?:what|do i|any|show|read|tell|check|my)").containsMatchIn(c) &&
            !re("^(?:add|create|schedule|set up|book|put)").containsMatchIn(c)
        ) return cmd("calendar_read", "day" to if (re("\\btomorrow\\b").containsMatchIn(c)) "tomorrow" else "today")
        val m = re("^(?:add|create|schedule|set up|book|put)(?: an?| the)? ?(event|calendar event|meeting|appointment|call|lunch|dinner|breakfast)?\\s*(.*)$").matchEntire(c)
            ?: return null
        // "schedule gym on monday at 5 pm": "schedule" with a day and a time is an event too.
        if (!re("\\b(?:event|meeting|appointment|calendar|call with|lunch|dinner|breakfast)\\b").containsMatchIn(c) &&
            !(re("^schedule ").containsMatchIn(c) && re("\\b(?:today|tomorrow|(?:sun|mon|tues|wednes|thurs|fri|satur)day)\\b").containsMatchIn(c) &&
                re("\\b\\d{1,2}(?:[: ]\\d{2})?\\s*(?:am|pm)\\b").containsMatchIn(c))) return null
        val kind = m.groupValues[1].lowercase()
        val title = (if (kind.isEmpty() || kind.contains("event")) m.groupValues[2] else "$kind ${m.groupValues[2]}")
            .replace(re("\\b(?:on )?(?:today|tomorrow|day after tomorrow|(?:on |this |next )?(?:sun|mon|tues|wednes|thurs|fri|satur)day)\\b"), "")
            .replace(re("\\b(?:at|for|by) \\d{1,2}(?:[: ]\\d{2})?\\s*(?:am|pm|a\\.m\\.|p\\.m\\.)?"), "")
            .replace(re("\\b(?:to|in|on) (?:my )?calendar\\b"), "").replace(Regex("\\s+"), " ").trim()
            .ifEmpty { "Meeting" }.replaceFirstChar { it.uppercase() }
        return cmd("calendar_add", "title" to title)
    }

    /** "create a contact named Hemant with number 98765 43210": the phone's own new-contact form, filled in and saved. */
    private fun contacts(c: String): Cmd? {
        re("^(?:create|add|save|make|new)(?: a| the)?(?: new)? contact(?: named| called| for| as)? (.+?)(?:,| with| and)?(?: (?:the )?(?:phone |mobile )?(?:number|phone|mobile)(?: is)?)? (\\+?\\d[\\d -]{5,16}\\d)$|^(?:save|add) (\\+?\\d[\\d -]{5,16}\\d) as (.+)$")
            .matchEntire(c)?.let {
                val name = it.groupValues[1].ifEmpty { it.groupValues[4] }.trim()
                val number = it.groupValues[2].ifEmpty { it.groupValues[3] }.replace(re("[ -]"), "")
                if (name.isEmpty() || name.split(" ").size > 4) return null
                return cmd("contact_add", "name" to name, "number" to number)
            }
        return null
    }

    private fun notesAndLists(c: String): Cmd? {
        re("^(?:add|put) (.+?) (?:to|on|in) (?:my |the )?(.+?) list$").matchEntire(c)?.let {
            val items = it.groupValues[1].split(re(",\\s*|\\s+and\\s+")).map { x -> x.trim() }.filter { x -> x.isNotEmpty() }
            return cmd("list_add", "list" to it.groupValues[2].trim().lowercase(), "items" to items.joinToString("|"))
        }
        re("^(?:remove|delete|take) (.+?) (?:from|off) (?:my |the )?(.+?) list$").matchEntire(c)?.let {
            return cmd("list_remove", "list" to it.groupValues[2].trim().lowercase(), "item" to it.groupValues[1].trim())
        }
        re("^(?:clear|empty|delete) (?:my |the )?(.+?) list$").matchEntire(c)?.let {
            return cmd("list_clear", "list" to it.groupValues[1].trim().lowercase())
        }
        re("^(?:what(?:'s| is) (?:on|in) |show |read |open )?(?:my |the )?(.+?) list\\??$").matchEntire(c)?.let {
            val list = it.groupValues[1].trim().lowercase()
            if (list.split(" ").size > 3) return null
            return cmd("list_show", "list" to list)
        }
        re("^(?:note down|note|take a note|make a note|remember|write down|save a note|(?:add|create|write|save|make|put) (?:a |an )?(?:new |quick )?note(?: saying| to say| for me)?)(?: that)?[:,]? (.+)$").matchEntire(c)?.let {
            return cmd("note_add", "text" to it.groupValues[1].trim())
        }
        if (re("^(?:read|show|what are) (?:my )?notes$|^my notes$").matches(c)) return cmd("notes_show")
        return null
    }

    private fun notifications(c: String): Cmd? {
        val who = re("^(?:what did|has|did) (.+?) (?:say|send|message|text|reply|replied|write)").find(c)?.groupValues?.get(1)
        val all = re("^(?:read|check|any|show|what are|do i have any)(?: my| new| the| all)?(?: new| unread)? (?:notifications|messages|texts|whatsapps)\\??$").matches(c)
        re("^(?:read|check|show|any)(?: my| the| new)? (whatsapp|sms|gmail|instagram|telegram|email) (?:messages|notifications|texts|chats|mails)\\??$").matchEntire(c)?.let {
            return cmd("notifications", "app" to it.groupValues[1].lowercase())
        }
        if (who == null && !all) return null
        return cmd("notifications", "who" to who)
    }

    /** Chats keep older messages above, so reading a whole chat scrolls up. */
    private fun chatDir(thing: String) = if (Regex("chat|conversation|thread").containsMatchIn(thing)) "up" else "down"

    private fun readScreen(c: String): Cmd? {
        // Vajra's own settings by voice (hands-free: no need to touch the settings screen).
        val setting = "(vajra live|live mode|live|act(?:ing)? while (?:i|you) (?:talk|speak)|hands[- ]?free(?: mode)?|wake ?word|read(?:ing)? answers(?: out loud| aloud)?|speaking answers|" +
            "ask(?:ing)? before sending(?: messages?)?|confirm(?:ing)? messages|ai (?:hearing|ears)|hear me with ai|" +
            "(?:let (?:the |my )?ai see|ai seeing) (?:the )?screen|screenshots?|team mode)"
        (re("^(?:(?:turn|switch|put) )?(on|off|enable|disable|start|stop) (?:the )?$setting$").matchEntire(c)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: re("^(?:turn |switch |put )?(?:the )?$setting (on|off)$").matchEntire(c)?.let { it.groupValues[2] to it.groupValues[1] })?.let { (w, what) ->
            val name = when {
                what.contains("while") -> "reactive"
                what.contains("live") -> "live"
                what.contains("hands") -> "handsfree"
                what.contains("wake") -> "wakeword"
                what.contains("answers") -> "speak"
                what.contains("sending") || what.contains("confirm") -> "confirmsend"
                what.contains("hear") || what.contains("ears") -> "aiears"
                what.contains("screen") -> "screen"
                else -> "team"
            }
            return cmd("vajra_setting", "name" to name, "on" to (w.lowercase() in setOf("on", "enable", "start")).toString())
        }
        // "send my log": the private log upload, now (LogUpload).
        if (re("^(?:send|upload|share|push) (?:my |the |vajra's )?(?:debug )?logs?(?: now| to my repo(?:sitory)?)?$").matches(c)) return cmd("log_send")
        // Swarm mode on/off (several AIs at once).
        re("^(?:(?:turn|switch) )?(on|off|start|stop|enable|disable) (?:the )?swarm(?: mode)?$|^(?:turn |switch )?(?:the )?swarm(?: mode)? (on|off)$|^(use|start) (?:the )?swarm(?: mode)?$").matchEntire(c)?.let { m ->
            val w = m.groupValues.drop(1).first { it.isNotEmpty() }.lowercase()
            return cmd("swarm", "on" to (w in setOf("on", "start", "enable", "use")).toString())
        }
        // Long reading: scroll through the whole page or chat, then answer (swarm splits the work).
        val whole = "(?:the |this )?(?:whole|entire|full|complete) (page|chat|conversation|thread|article|document|doc|email|mail|screen|group chat)"
        re("^(?:summari[sz]e|sum up|tldr(?: of)?|give me (?:a )?summary of) $whole$").matchEntire(c)?.let {
            return cmd("screen", "mode" to "whole", "q" to "Summarise this ${it.groupValues[1]}", "dir" to chatDir(it.groupValues[1]))
        }
        re("^(?:read|go through|scan|check) $whole and (.+)$").matchEntire(c)?.let {
            return cmd("screen", "mode" to "whole", "q" to it.groupValues[2].replaceFirstChar { ch -> ch.uppercase() }, "dir" to chatDir(it.groupValues[1]))
        }
        if (re("^(?:read (?:this|it|the screen|this page|this (?:out|aloud))|read (?:it|this) (?:out|aloud)|read out (?:this|the screen))$").matches(c))
            return cmd("screen", "mode" to "read")
        if (re("^(?:summari[sz]e|sum up|tldr|give me (?:a )?summary of|what(?:'s| is) (?:on )?(?:this|my|the) (?:screen|page))(?: this| the screen| this page| it| this article)?$").matches(c))
            return cmd("screen", "mode" to "summarise")
        re("^translate (?:this|the screen|this page|it)(?: (?:to|into) (\\w+))?$").matchEntire(c)?.let {
            return cmd("screen", "mode" to "translate", "lang" to it.groupValues[1].ifEmpty { "English" })
        }
        return null
    }

    private fun sharePhoto(c: String): Cmd? {
        val m = re("^(?:send|share|forward) (?:my |the )?(?:last|latest|recent|newest) (?:photo|picture|pic|image|screenshot)(?: i took)? (?:to|with) (.+?)(?: on (whatsapp))?$").matchEntire(c)
            ?: return null
        return cmd("share_photo", "who" to m.groupValues[1].trim(), "screenshot" to re("screenshot").containsMatchIn(c))
    }

    private fun camera(c: String): Cmd? = when {
        re("^(?:take|click|capture|snap|shoot) (?:a |my )?selfie$").matches(c) -> cmd("camera", "mode" to "selfie")
        re("^(?:take|click|capture|snap|shoot)(?: a| the| one)? (?:photo|picture|pic|snap|shot)(?: now)?$|^(?:say )?cheese$|^(?:photo|picture) (?:lo|le lo|click karo)$").matches(c) -> cmd("camera", "mode" to "photo")
        re("^(?:record|take|start|shoot)(?: a)? video$|^start recording$").matches(c) -> cmd("camera", "mode" to "video")
        re("^scan (?:a |the |this )?(?:qr|qr code|barcode|code)$").matches(c) -> cmd("camera", "mode" to "qr")
        else -> null
    }

    private fun maps(c: String): Cmd? {
        // "show Dadar on the map", "find Thane on google maps", "where is Juhu on the map": a place search in Maps.
        re("^(?:show|find|locate|search(?: for)?|look up|where is)(?: me)? (.+?) (?:on|in) (?:the )?(?:google )?maps?$").matchEntire(c)?.let {
            return cmd("site_search", "site" to "maps", "q" to it.groupValues[1].trim())
        }
        // "directions from home to work", "best route between home and office": the route with its travel time.
        re("^(?:(?:get |show |find )?(?:me )?(?:the )?(?:best |fastest |quickest |shortest )?(?:directions|route|way)|navigate|drive|how long does it take|travel time) (?:from|between) (.+?) (?:to|and) (.+?)$").matchEntire(c)?.let {
            return cmd("route", "from" to it.groupValues[1].trim(), "place" to it.groupValues[2].trim())
        }
        re("^(?:(?:start )?navigat(?:ion|ing)|navigate|take me|drive|directions|get directions|show (?:me )?(?:the )?(?:way|route)|how (?:do i|to|can i|should i) (?:get|go|reach)|route|go) (?:to |for )?(.+)$").matchEntire(c)?.let {
            val place = it.groupValues[1].trim()
            // "take me to whatsapp" / "go to settings" mean the app or screen, not a journey.
            val p = place.lowercase().replace(Regex("^(?:the|my) "), "").replace(Regex(" (?:app|application|screen|page|tab|settings)$"), "")
            if (p in Intents.KNOWN_APPS || re(" (?:screen|page|tab|app|settings)$").containsMatchIn(place) ||
                c.startsWith("go ", true) && !re("^go to (?:the )?(?:office|work|home|airport|station|hospital)$").matches(c)) return@let
            return cmd("navigate", "place" to place)
        }
        re("^where (?:is|are) the (?:nearest|closest) (.+?)\\??$").matchEntire(c)?.let { return cmd("nearby", "what" to it.groupValues[1].trim()) }
        re("^(?:find |show |search |are there )?(?:me )?(?:any )?(?:the )?(?:nearest |nearby |closest )?(.+?) (?:near me|nearby|around me|close by)\\??$|^(?:find |show )?(?:the )?(?:nearest|closest) (.+)$").matchEntire(c)?.let {
            return cmd("nearby", "what" to it.groupValues[1].ifEmpty { it.groupValues[2] }.trim())
        }
        if (re("^where am i\\??$|^(?:show|open) (?:me )?(?:my )?(?:location|current location)$|^what(?:'s| is) my (?:current |exact )?location\\??$|^my (?:current )?location$").matches(c)) return cmd("where_am_i")
        re("^(?:how far is|how long (?:to|will it take to get to)|distance to) (.+?)\\??$").matchEntire(c)?.let {
            return cmd("route", "place" to it.groupValues[1])
        }
        return null
    }

    private fun searches(c: String): Cmd? {
        re("^google (.+)$").matchEntire(c)?.let {
            if (!re(" (?:on|in) (?:youtube|maps|google maps|amazon|flipkart|play store|wikipedia)$").containsMatchIn(c) && !re("\\b(?:this|that) (?:photo|image|picture|screen)\\b|\\blens\\b").containsMatchIn(c))
                return cmd("web_search", "q" to it.groupValues[1])
        }
        // "search google for weather in mumbai", "search youtube for lofi": the site comes first.
        re("^(?:search|look up|check) (google|the web|web|wikipedia) (?:for|about) (.+)$").matchEntire(c)?.let { m ->
            val site = m.groupValues[1].lowercase().replace("google maps", "maps").replace(Regex("^(?:the web|web)$"), "google")
            return cmd("site_search", "site" to site, "q" to m.groupValues[2].trim())
        }
        re("^(?:search|look up|find|google|check|look for|show me)(?: for)? (.+?) (?:on|in|using) (?:the )?([\\p{L}\\d .]+?)(?: app)?$").matchEntire(c)?.let { m ->
            val site = m.groupValues[2].lowercase().trim()
            val q = m.groupValues[1]
            if (site in setOf("youtube", "amazon", "flipkart", "play store", "google play", "wikipedia", "maps", "google maps", "google", "the web", "web", "internet", "chrome", "browser"))
                return cmd("site_search", "site" to site.replace("google maps", "maps").replace(Regex("^(?:the web|web|internet|chrome)$"), "google"), "q" to q,
                    "browser" to if (site == "chrome") "chrome" else null)
            // Another app: open it and use its own search box ("search biryani on zomato").
            // A name we don't know may be an installed app or a place ("weather in mumbai"): the phone decides.
            if (site in Intents.KNOWN_APPS) return cmd("open_and_search", "app" to site, "q" to q)
            if (site.split(" ").size <= 3 && !re("^(?:this|that|my|the) (?:page|screen|photo|image|chat)$|^(?:this|here|it)$").matches(site))
                return cmd("app_or_web_search", "app" to site, "q" to q, "full" to "$q ${c.substringAfter(q).trim()}")
        }
        re("^(?:install|download|get|update) (?:the )?(.+?)(?: app)?(?: (?:from|on) (?:the )?play ?store)?$").matchEntire(c)?.let {
            val name = it.groupValues[1].trim()
            val appish = re("\\bapp\\b|play ?store").containsMatchIn(c) || c.startsWith("install", true) ||
                (c.startsWith("download", true) && name.split(" ").size <= 2 && !re("\\b(?:this|that|it|file|photo|video|song|pdf|image|picture|movie|document|attachment|all)\\b").containsMatchIn(name))
            if (appish) return cmd("install", "q" to name)
        }
        re("^how (?:do (?:you|i)|to|would you) say (.+?) in (\\w+)\\??$").matchEntire(c)?.let {
            return cmd("translate_text", "text" to it.groupValues[1], "lang" to it.groupValues[2])
        }
        re("^translate (.+?) (?:to|into|in) (\\w+)$").matchEntire(c)?.let {
            return cmd("translate_text", "text" to it.groupValues[1], "lang" to it.groupValues[2])
        }
        if (re("^how(?:'s| is) the weather|^(?:what(?:'s| is) the )?(?:weather|temperature|forecast)(?: (?:like )?(?:today|tomorrow|now|outside|in .+))?\\??$|^(?:is it|will it) (?:going to )?rain|^(?:check|tell me|show me|show|get|give me)(?: me)? (?:the |today's )?(?:weather|forecast|temperature)(?: (?:today|tomorrow|now|outside|in .+))?$").containsMatchIn(c))
            return cmd("weather", "q" to c)
        re("^(?:search|look up|find|look for) (?:on |in )?(?:the )?([a-z][a-z ]{1,20}?)(?: app)? for (.+)$").matchEntire(c)?.let { m ->
            val app = m.groupValues[1].trim()
            if (app != "google" && app != "web" && app != "internet" && Intents.KNOWN_APPS.any { it.equals(app, true) })
                return cmd("open_and_search", "app" to app, "q" to m.groupValues[2])
        }
        if (re("^(?:open|start|create|add)? ?(?:a |another )?new (?:browser |chrome )?tab$").matches(c)) return cmd("new_tab")
        // Facts about this phone, answered instantly from the phone itself.
        if (re("\\b(?:android|os|software) version\\b|^which android\\b|^what android\\b").containsMatchIn(c)) return cmd("phone_info", "what" to "android")
        if (re("\\b(?:model|model name|model number)\\b.*\\b(?:phone|device|mobile)\\b|\\bwhich phone (?:is this|do i have)\\b|^what phone is this").containsMatchIn(c)) return cmd("phone_info", "what" to "model")
        if (re("\\b(?:storage|space|memory)\\b.*\\b(?:free|left|available|remaining|used)\\b|\\b(?:free|available) (?:storage|space)\\b").containsMatchIn(c)) return cmd("phone_info", "what" to "storage")
        if (re("^(?:start|begin|run|open|turn on) (?:the |a )?stop ?watch$|^stop ?watch (?:start|chalu)(?: karo)?$").matches(c)) return cmd("stopwatch")
        re("^(?:google|search(?: google)?(?: for)?|look up|search the web for) (.+)$").matchEntire(c)?.let {
            if (re("\\b(?:this|that) (?:photo|image|picture|screen)\\b|\\blens\\b").containsMatchIn(c)) return null
            return cmd("web_search", "q" to it.groupValues[1])
        }
        return null
    }

    private fun settingsAndToggles(c: String): Cmd? {
        if (re("^(?:silence|mute) (?:my |all )?(?:notifications|calls)(?: with| using)? (?:do not disturb|dnd)$|^(?:put|switch) (?:the phone |my phone )?(?:on|in|into|to) (?:do not disturb|dnd)(?: mode)?$").matches(c))
            return cmd("setting", "thing" to "do not disturb", "want" to "on")
        if (re("^(?:turn on |switch on |enable |use )?(?:the )?light (?:mode|theme)(?: on)?(?: please)?$|^(?:switch|change|go) (?:back )?to light (?:mode|theme)$").matches(c))
            return cmd("setting", "thing" to "dark mode", "want" to "off")
        // "screen rotation", "auto-rotate", "power saving mode", "dnd mode", "wifi chalu karo", "dark mode on karo"
        val c2 = c.replace(re(" (?:chalu|on) (?:karo|kar do|please)$"), " on").replace(re(" (?:band|off) (?:karo|kar do|please)$"), " off")
            .replace(re("^(?:activate|switch on)\\b"), "turn on").replace(re("^(?:deactivate|switch off)\\b"), "turn off")
            .replace(re("\\b(?:screen rotation|auto[- ]rotate(?: screen)?|autorotate|rotate screen)\\b"), "auto rotate")
            .replace(re("\\b(?:power saving|battery saver|battery saving)(?: mode)?\\b"), "battery saver")
            .replace(re("\\b(?:do not disturb|dnd)(?: mode)?\\b"), "do not disturb")
        if (c2 != c) return settingsAndToggles(c2.trim())
        val m = re("^(?:turn |switch )?(on|off|enable|disable)? ?(?:the |my )?(wi-?fi|wifi|bluetooth|mobile data|data|internet|hotspot|nfc|location|gps|airplane mode|flight mode|aeroplane mode|dark mode|dark theme|night mode|battery saver|power saving|do not disturb|dnd|auto[- ]?rotate|rotation)(?: (on|off))?$|^(?:open|show|go to) (?:the )?(wi-?fi|bluetooth|display|sound|battery|storage|apps?|notification|location|security|privacy|date and time|language|accessibility|developer)(?: settings)?$")
            .matchEntire(c) ?: return null
        val thing = (m.groupValues[2].ifEmpty { m.groupValues[4] }).lowercase().let { if (it == "dark theme" || it == "night mode") "dark mode" else it }
        val want = (m.groupValues[1].ifEmpty { m.groupValues[3] }).lowercase().let {
            when (it) { "on", "enable" -> "on"; "off", "disable" -> "off"; else -> "" }
        }
        return cmd("setting", "thing" to thing, "want" to want)
    }

    /** "set screen timeout to 2 minutes", "make the screen stay on for 5 minutes", "make the font size larger". */
    private fun displayExtras(c: String): Cmd? {
        re("^(?:change |set |make |put )?(?:the )?screen ?(?:time ?out|timeout|sleep)(?: time)? (?:to |for |at )?(\\d{1,3}) ?(minutes?|mins?|seconds?|secs?)$|^(?:make|keep|let) (?:the )?(?:screen|display) (?:stay on|stay awake|on) (?:for )?(\\d{1,3}) ?(minutes?|mins?|seconds?|secs?)$")
            .matchEntire(c)?.let {
                val n = it.groupValues[1].ifEmpty { it.groupValues[3] }.toInt()
                val unit = it.groupValues[2].ifEmpty { it.groupValues[4] }
                return if (unit.startsWith("s")) cmd("screen_timeout", "sec" to n) else cmd("screen_timeout", "min" to n)
            }
        re("^(?:make|set|change|increase|decrease|reduce|turn up|turn down)(?: the)? (?:font|text|letter)(?: size)?(?: (?:to|a bit|much))?(?: (larger|bigger|large|big|huge|largest|biggest|smaller|small|tiny|smallest|normal|default|medium|regular))?$|^(?:bigger|larger|smaller) (?:font|text)$")
            .matchEntire(c)?.let {
                val w = it.groupValues[1].lowercase()
                val scale = when {
                    w in setOf("huge", "largest", "biggest") -> 1.3
                    w in setOf("larger", "bigger", "large", "big") -> 1.15
                    w in setOf("smaller", "small", "tiny", "smallest") -> 0.85
                    w in setOf("normal", "default", "medium", "regular") -> 1.0
                    re("^(?:increase|turn up)|\\b(?:bigger|larger)\\b").containsMatchIn(c) -> 1.15
                    re("^(?:decrease|reduce|turn down)|\\bsmaller\\b").containsMatchIn(c) -> 0.85
                    else -> return null
                }
                return cmd("font_size", "scale" to scale)
            }
        return null
    }

    private fun deviceActions(c: String): Cmd? = when {
        re("^(?:restart|reboot|power off|shut ?down|switch off|turn off)(?: the| my)?(?: phone| mobile| device)?$|^power (?:menu|options|button)$").matches(c) &&
            !re("^turn off$").matches(c) -> cmd("power_menu")
        re("^(?:split screen|multi ?window|open split screen)$").matches(c) -> cmd("split_screen")
        re("^(?:open |show )?(?:the )?quick settings$|^(?:pull down|open) (?:the )?(?:control|quick) (?:panel|centre|center)$").matches(c) -> cmd("quick_settings")
        re("^(?:open )?(?:phone )?settings$").matches(c) -> cmd("settings_home")
        else -> null
    }
}

/**
 * The instant part of Agent.run, step by step, WITHOUT doing anything: used by the tests
 * to see how a command will be understood. Keep in step with Agent.run.
 * Each step is "skill:", "inapp:", "everyday:", "intent:", "question" or "model: <rest>".
 */
object Router {
    private val RISKY = Regex("\\b(?:pay|send|delete|remove|buy|order|purchase|transfer|confirm|submit|post|install|uninstall|book|call)\\b", RegexOption.IGNORE_CASE)

    // A step that uses an earlier step's result ("send the travel time to...", "tell me the temperature shown", "pay ...").
    private val WORDS_INSIDE = Regex("\\b(?:send|share|forward|tell|message|text|sms|whatsapp|email|mail)\\b.*\\b(?:it|that|this|the (?:result|answer|time|route|travel time|temperature|score|price|link|eta))\\b|\\bthen tell\\b|\\bshown\\b|\\bon (?:the|my|this) screen\\b|\\bpay\\b|\\bread (?:the|it|that)\\b|\\{", RegexOption.IGNORE_CASE)

    /**
     * Several commands that the instant rules each understand fully ("set an alarm for 7 and turn on dark mode and open
     * the clock"): no planning call is needed; the clause loop does them one by one, instantly. Anything with someone's
     * words, a search, a question or a result to pass on still goes to the AI planner.
     */
    fun allInstant(raw: String, start: Ctx = Ctx()): Boolean {
        val full = Lang.normalise(raw)
        if (WORDS_INSIDE.containsMatchIn(full) || Intents.clauses(full).size < 2 || !Rules.splitIsBetter(full, start)) return false
        return plan(full, start).none { it.startsWith("model:") || it.startsWith("maybe:") || it == "question" || it.startsWith("session:") ||
            it.startsWith("skill:message") && Regex("\\b(?:and|then)\\b").containsMatchIn(it.substringAfter("what=")) }
    }

    fun plan(raw: String, start: Ctx = Ctx()): List<String> {
        val full = Lang.normalise(raw)
        if (full.isBlank()) return listOf("empty")
        Rules.session(full)?.let { return listOf("session:$it") }
        if (!Rules.splitIsBetter(full, start)) {
            Rules.skill(full)?.let { return listOf("skill:$it") }
            Rules.inApp(full, start)?.let { return listOf("inapp:$it") }
            Rules.everyday(full, start)?.let { return listOf("everyday:$it") }
        }
        val parts = Intents.clauses(full)
        val out = ArrayList<String>()
        var ctx = start
        var i = 0
        while (i < parts.size) {
            if (parts.size > 1 || !parts[0].equals(full, true)) {
                val r = Rules.skill(parts[i])?.let { "skill:$it" } ?: Rules.inApp(parts[i], ctx)?.let { "inapp:$it" }
                    ?: Rules.everyday(parts[i], ctx)?.let { "everyday:$it" }
                if (r != null) { out.add(r); i++; continue }
            }
            val a = Intents.parse(parts[i])
            if (a == null) {
                // Agent.quickFallback: maybe an installed app's name, maybe a button on screen (decided on the phone).
                val c = parts[i].lowercase()
                val words = c.split(" ").size
                if (Rules.isQuestion(c) || RISKY.containsMatchIn(c)) break
                val maybe = listOfNotNull(
                    if (words <= 3) "app?" else null,
                    if (!ctx.onHome && words <= 4) Rules.buttonName(c)?.let { b -> "button?$b" } else null,
                )
                if (maybe.isEmpty()) break
                out.add("maybe:" + maybe.joinToString("/") + " else model")
                break
            }
            out.add("intent:" + Intents.describe(a))
            if (a.optString("type") == "open") ctx = Ctx(onHome = false, app = a.optString("name"), hour = ctx.hour)
            if (a.optString("type") == "home") ctx = Ctx(onHome = true, hour = ctx.hour)
            i++
        }
        if (i == parts.size) return out
        if (i == 0 && Rules.isQuestion(full)) return listOf("question")
        out.add("model: " + parts.drop(i).joinToString(" and "))
        return out
    }
}
