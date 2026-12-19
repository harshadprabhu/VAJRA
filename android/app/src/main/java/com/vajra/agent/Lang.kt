package com.vajra.agent

/**
 * Cleans up how people really talk before anything else reads the command:
 * fillers ("umm", "bro", "quickly"), Hinglish ("WhatsApp kholo", "mummy ko call karo"),
 * and common speech-to-text slips.
 */
object Lang {

    private val fillers = Regex(
        // ("like" is NOT a filler: "like this video")
        "\\b(?:um+|uh+|hm+|erm|er|ah+|ok so|so|basically|actually|just|quickly|real quick|right now|for me|" +
            "bro|bhai|yaar|dude|na|naa|please|pls|plz|kindly|jaldi|zara|thoda|abhi)\\b",
        RegexOption.IGNORE_CASE
    )
    /** "I want to open X", "can you open X", "let's open X" -> "open X". */
    private val wantTo = Regex(
        "^(?:(?:i )?(?:want to|wanna|need to|would like to|'d like to|wish to)|i'd like to|let'?s|help me|go ahead and|" +
            "can you|could you|would you|will you|can u|could u|you should|try to|i said)\\s+",
        RegexOption.IGNORE_CASE
    )
    /** Common speech-to-text and typing slips, fixed word by word. */
    private val slips = listOf(
        "\\b(?:opn|oepn|opne|ope|oen|opem)\\b" to "open",
        "\\b(?:clsoe|cloes|colse|clos)\\b" to "close",
        "\\b(?:what's app|whats app|watsapp|whatsap|watsap|whatsaap|whtsapp|watsaap|whatapp)\\b" to "WhatsApp",
        "\\b(?:you tube|utube|youtub|yutube)\\b" to "YouTube",
        "\\binsta gram\\b" to "Instagram",
        "\\bflash light\\b" to "flashlight",
        "\\b(?:whats|wats|wat's|wat is|wht is|whts)\\b" to "what's",
        "\\b(?:hows)\\b" to "how's",
        "\\bwhere's\\b" to "where is",
        "\\b(?:tmrw|tmr|tomm?or?row|tomorow)\\b" to "tomorrow",
        "\\b(?:msg)\\b" to "message",
        "\\b(?:pic)\\b" to "photo",
        "\\b(?:mins?)\\b" to "minutes",
        "\\b(?:secs?)\\b" to "seconds",
        "\\bwi fi\\b" to "wifi",
        "\\bblue tooth\\b" to "bluetooth",
        "\\bscreen shot\\b" to "screenshot",
        "^open up\\b" to "open",
        "\\bplay (?:the )?(?:song|track) (?!again\\b|it\\b|once more\\b)" to "play ",
        "^capture (?:the |my )?(?:screen|display)$" to "take a screenshot",
        "^(?:make|put|turn) the (?:volume|sound) (?:to |at )?(\\d{1,3}) ?(?:%|percent)$" to "set volume to $1 percent",
        "^mute the (?:phone|volume|sound|ringer)$" to "mute",
        "^put on (.+?) on (youtube|spotify)$" to "play $1 on $2",
        "^(?:start|make|place|do) (?:a |an )?video call (?:with|to) " to "video call ",
        "^(?:start|make|place) (?:a |an )?(?:voice |audio |phone )?call (?:with|to) " to "call ",
        // Speech-to-text often writes the command in another tense: "opened YouTube", "opening camera" (a short name only:
        // "opening hours of DMart" is a question).
        "^(?:opened|opening) (?=\\S+(?: \\S+){0,2}$)(?!.*\\b(?:hours?|times?|balance|ceremony|soon|now)\\b)" to "open ",
        // "Excalidraw" is heard as "excel draw" and friends
        "\\b(?:excel ?draw(?:ing)?|excali ?draw|excalibur draw|excel raw|ex cali draw|escali draw|exca draw|excalidra)\\b" to "excalidraw",
        "^(?:google|search|search for|find) excalidraw$" to "open excalidraw",
        "\\b(?:samsung note|samsung notes app)\\b" to "samsung notes",
        // "type hi" is often heard as "typhoid"; "type" as "typed" / "tight" / "time" before words
        "^typhoid\\b" to "type hi",
        "^(?:typed|types|tipe|taip) " to "type ",
        "\\bgo back (?:twice|two times|2 times)\\b" to "go back and go back",
        "^back back$" to "go back and go back",
        // "search for weather in delhi on google" is a web search, not the app "delhi on google".
        "^search (?:for )?(.+?) on google$" to "google $1",
    ).map { (p, r) -> Regex(p, RegexOption.IGNORE_CASE) to r }

    private val NOW_BUTTON = Regex("(?:not|buy|order|book|pay|shop|apply|register|join|download|install|subscribe|sign|start|try|get|donate|watch|listen|read|learn|claim|upgrade|renew|checkout|enroll|reserve)", RegexOption.IGNORE_CASE)
    private val NOW_MEDIA = Regex("(?:pause|stop|play|resume|next|previous|skip|mute|unmute)", RegexOption.IGNORE_CASE)
    private val wake = Regex("^(?:(?:hey|hi|hello|ok|okay|yo|oye|arre|listen)[,]? )?(?:vajra|vajr|bajra|wajra|vadra|vajara)[,.!]?\\s*", RegexOption.IGNORE_CASE)

    /** Hinglish phrases rewritten to English. Order matters: longer phrases first. */
    private val hinglish = listOf(
        "(?:band karo|band kar do|bandh karo|close karo)" to "close this",
        "(?:the )?(wi-?fi|bluetooth|mobile data|data|internet|hotspot|torch|flashlight|location|gps|dark mode|dark theme|light mode|silent mode|dnd|do not disturb|nfc|airplane mode|flight mode|power saving mode|power saving|battery saver|power saver|auto-? ?rotate|screen rotation|rotation|vibration|vibrate) (?:on|chalu|start|shuru) (?:karo|kar do|kardo|kar)" to "turn on $1",
        "(?:the )?(wi-?fi|bluetooth|mobile data|data|internet|hotspot|torch|flashlight|location|gps|dark mode|dark theme|light mode|silent mode|dnd|do not disturb|nfc|airplane mode|flight mode|power saving mode|power saving|battery saver|power saver|auto-? ?rotate|screen rotation|rotation|vibration|vibrate) (?:off|band|bandh) (?:karo|kar do|kardo|kar)" to "turn off $1",
        "(?:gaana|gana|song|music|video|gaane) (?:band|rok|ruk|pause) (?:karo|kar do|kardo|do)" to "pause",
        "(?:gaana|gana|song|music|gaane) (?:bajao|chalao|lagao)" to "play music",
        "(?:awaaz|awaz|volume|sound) (?:badhao|tez karo|badha do|up karo|zyada karo)" to "volume up",
        "(?:time|samay|waqt) (?:kya )?(?:hua|ho gaya|hai|hua hai|ho gaya hai)|kitne baje(?: hain| hai)?|kya time (?:hua|hai|ho gaya)(?: hai)?" to "what time is it",
        "aaj (?:kya )?(?:date|tareekh|tarikh) hai|(?:date|tareekh|tarikh) kya hai" to "what's the date today",
        "(?:awaaz|awaz|volume|sound) (?:kam karo|dheere karo|kam kar do|down karo|ghatao)" to "volume down",
        "(?:brightness|roshni) (?:badhao|zyada karo|badha do|up karo)" to "brightness up",
        "(?:brightness|roshni) (?:kam karo|ghatao|kam kar do|down karo)" to "brightness down",
        "(?:photo|pic|picture|foto) (?:khicho|khich lo|lo|le lo|lelo|click karo|nikalo)" to "take a photo",
        "selfie (?:lo|le lo|lelo|khicho|click karo)" to "take a selfie",
        "google (?:pe|par|mein|me) (.+?) (?:search karo|search kar do|dhundo|dhoondo|khojo)" to "google $1",
        "(.+?) (?:pe|par|mein|me) (.+?) (?:search karo|dhundo|dhoondo|khojo)" to "search for $2 on $1",
        "(.+?) (?:pe|par|mein|me) (.+?) (?:bajao|chalao|lagao|play karo)" to "play $2 on $1",
        "(\\d{1,2}(?::\\d{2})?) baje (?:utha dena|uthana|jaga dena|jagana)" to "wake me up at $1",
        "(.+?) (?:shopping|grocery|groceries) list (?:mein|me|main|par|pe) (?:daal do|dal do|daalo|dalo|add karo|add kar do|likh do)" to "add $1 to my shopping list",
        "(.+?) (?:likho|likh do|type karo|type kar do|type kar)" to "type $1",
        "(.+?) ko call karo" to "call $1",
        "(.+?) ko phone karo" to "call $1",
        // "ki" starts the message: "Suresh ko message karo ki the meeting is moved" (the name ends at "ko").
        "whatsapp (?:karo|kar do|bhejo) (.+?) ko (?:ki|ke) (.+)" to "whatsapp $1 saying $2",
        "(.+?) ko whatsapp (?:karo|kar do|bhejo) (?:ki|ke) (.+)" to "whatsapp $1 saying $2",
        "message (?:karo|kar do|bhejo) (.+?) ko (?:ki|ke) (.+)" to "message $1 saying $2",
        "(.+?) ko message (?:karo|bhejo|kar do) ki (.+)" to "message $1 saying $2",
        "whatsapp (?:karo|kar do|bhejo) (.+?) ko(?: ki| ke)? (.+)" to "whatsapp $1 $2",
        "(.+?) ko whatsapp (?:karo|kar do|bhejo)(?: ki| ke)? (.+)" to "whatsapp $1 $2",
        "message (?:karo|kar do|bhejo) (.+?) ko(?: ki| ke)? (.+)" to "message $1 $2",
        "(.+?) ko message (?:karo|bhejo|kar do)(?: ki)? (.+)" to "message $1 $2",
        "(.+?) ko (.+?) (?:bhejo|bhej do)" to "send $2 to $1",
        "(.+?) ko (?:message|msg) (?:karo|bhejo|kar do)" to "message $1",
        "(.+?) ko video call karo" to "video call $1",
        "(.+?) ko (?:bolo|batao) ki (.+)" to "tell $1 that $2",
        "(.+?) (?:kholo|khol do|kholna|open karo|open kar|open kar do|open kardo|chalu karo|chalu kar|start karo|start kar)" to "open $1",
        "(.+?) (?:band karo|band kar do|bandh karo|close karo)" to "close $1",
        "(.+?) (?:dhundo|search karo|dhoondo)" to "search for $1",
        "(.+?) (?:bajao|chalao|play karo)" to "play $1",
        "(?:peeche|wapas) (?:jao|chalo)" to "go back",
        "home (?:pe|par) jao" to "go home",
        "(?:torch|flash ?light) (?:on|chalu) karo" to "turn on the flashlight",
        "(?:torch|flash ?light) (?:off|band) karo" to "turn off the flashlight",
        "awaaz (?:badhao|tez karo)" to "volume up",
        "awaaz (?:kam karo|dheere karo)" to "volume down",
        "(\\d+) baje (?:ka )?alarm (?:lagao|laga do|set karo)" to "set an alarm for $1",
        "(?:kitne baje hai|kitne baje|time kya hua|time kya hai|kya time hua|kya time hai|time batao)" to "what time is it",
        "(?:aaj (?:ki )?date kya hai|date kya hai|aaj kya date hai|aaj kaun sa din hai)" to "what's the date",
        "(?:battery kitni hai|kitni battery hai|battery kitna hai)" to "how much battery",
        "screenshot (?:lo|le lo|lelo)" to "take a screenshot",
    ).map { (p, r) -> Regex("^$p$", RegexOption.IGNORE_CASE) to r }

    fun normalise(raw: String): String {
        var c = raw.trim().replace(Regex("[\u2019\u2018`]"), "'")
        c = c.replace(wake, "").trim().trim(',', '.', '!', ' ')
        // Filler words only at the start and end: inside a message they are the message ("send hello bro").
        val lead = Regex("^(?:(?:" + fillers.pattern + ")[,.!]?\\s+)+", RegexOption.IGNORE_CASE)
        val tail = Regex("(?:[,.!]?\\s+(?:" + fillers.pattern + "))+[,.!?]*$", RegexOption.IGNORE_CASE)
        for ((re, rep) in slips) c = c.replace(re, rep)
        repeat(3) {
            c = c.replace(lead, "")
            // After "send / tell / type ..." the end of the sentence is the message: only "please" goes.
            // (also when the message is the last of several steps: "turn on the torch then send ... on a call right now")
            c = if (Regex("(?:^|(?:,|\\bthen|\\band|\\bafter that)\\s+)(?:send|tell(?! me\\b)|message|text|reply|say|type|write|ask|wish|note|remind|ping|sms)\\b", RegexOption.IGNORE_CASE).containsMatchIn(c))
                c.replace(Regex("(?:[,.!]?\\s+(?:please|pls|plz))+[,.!?]*$", RegexOption.IGNORE_CASE), "")
            // A "now" at the very end is filler too ("find cat videos on youtube now" was read as the app "youtube now"),
            // but not after someone's words, where it may be the message ("tell mom I'm leaving now").
            else c.replace(tail, "").let { t -> Regex("(?:[,.!]?\\s+(?:now|right away|immediately))+[,.!?]*$", RegexOption.IGNORE_CASE).find(t)
                // ...only after a request of 3+ words: "not now" and "buy now" are buttons.
                // ...after 3+ words, after 2 that aren't a button ("call arjun now", "brightness 40% now"; not "buy it now"),
                // or after a one-word media command ("pause now").
                ?.takeIf { m -> t.substring(0, m.range.first).trim().split(Regex("\\s+")).let { w -> w.size >= 3 ||
                    (w.size == 2 && !NOW_BUTTON.matches(w[0])) || (w.size == 1 && NOW_MEDIA.matches(w[0])) } }?.let { t.substring(0, it.range.first) } ?: t }
            c = c.trim().trim(',', '.', '!', ' ')
            c = c.replace(wantTo, "").trim()
        }
        c = c.replace(Regex("\\s+"), " ")
        // Hinglish is rewritten part by part: in "turn on wifi, then photos kholo" only "photos kholo" becomes "open photos".
        val joins = Regex("(?:,\\s*|\\s+)(?:and then|and also|after that|then|and|phir|aur)\\s+|,\\s*", RegexOption.IGNORE_CASE).findAll(c).toList()
        val out = StringBuilder(); var at = 0
        for (j in joins + listOf<MatchResult?>(null)) {
            val end = j?.range?.first ?: c.length
            var part = c.substring(at, end)
            for ((re, rep) in hinglish) if (re.matches(part)) { part = re.replace(part, rep); break }
            out.append(part); if (j != null) { out.append(j.value); at = j.range.last + 1 }
        }
        c = out.toString()
        return c.replace(Regex("\\s+"), " ").trim().trim(',', ' ')
    }

    // Spoken numbers for timers and alarms
    private val small = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15,
        "twenty" to 20, "thirty" to 30, "forty" to 40, "forty five" to 45, "fifty" to 50, "sixty" to 60,
    )

    fun number(word: String): Int? = word.trim().toIntOrNull() ?: small[word.trim().lowercase()]

    /** "10 minutes", "an hour and a half", "half an hour", "90 seconds" -> seconds. */
    fun durationSeconds(text: String): Int? {
        val t = text.lowercase()
        if (Regex("\\bhalf an? hour\\b").containsMatchIn(t)) return 1800
        if (Regex("\\b(?:an?|one) hour and a half\\b").containsMatchIn(t)) return 5400
        var total = 0
        var found = false
        Regex("(\\d+|an?|one|two|three|four|five|six|seven|eight|nine|ten|fifteen|twenty|thirty|forty five|forty|fifty|sixty)\\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\\b")
            .findAll(t).forEach { m ->
                val n = number(m.groupValues[1]) ?: return@forEach
                found = true
                total += when {
                    m.groupValues[2].startsWith("h") -> n * 3600
                    m.groupValues[2].startsWith("m") -> n * 60
                    else -> n
                }
            }
        return if (found && total > 0) total else null
    }

    /**
     * Clock time in a phrase: "6:30 am", "7 pm", "18:45", "at 6". Returns (hour 0-23, minute).
     * Without am/pm, picks the next time that hour comes round.
     */
    fun clockTime(text: String, nowHour: Int): Pair<Int, Int>? {
        val t = text.lowercase().replace(".", "")
        if (Regex("\\bnoon\\b").containsMatchIn(t)) return 12 to 0
        if (Regex("\\bmidnight\\b").containsMatchIn(t)) return 0 to 0
        val m = Regex("\\b(\\d{1,2})(?:[: ](\\d{2}))?\\s*(am|pm|a m|p m)?\\b").findAll(t)
            .firstOrNull { it.groupValues[1].toInt() in 0..23 && (it.groupValues[2].isNotEmpty() || it.groupValues[3].isNotEmpty() || Regex("\\b(?:at|for|by)\\s+${it.groupValues[1]}\\b").containsMatchIn(t)) }
            ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
        val ampm = m.groupValues[3].replace(" ", "")
        when {
            ampm == "pm" && h < 12 -> h += 12
            ampm == "am" && h == 12 -> h = 0
            ampm.isEmpty() && h in 1..11 && Regex("\\b(?:evening|tonight|night)\\b").containsMatchIn(t) -> h += 12
            ampm.isEmpty() && h in 1..11 && Regex("\\b(?:morning|wake me|wake up)\\b").containsMatchIn(t) -> {}
            ampm.isEmpty() && h in 1..11 && h <= nowHour -> h += 12
        }
        return h.coerceIn(0, 23) to min
    }
}
