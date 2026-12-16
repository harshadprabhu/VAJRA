package com.vajra.agent

/**
 * Cleans up how people really talk before anything else reads the command:
 * fillers ("umm", "bro", "quickly"), Hinglish ("WhatsApp kholo", "mummy ko call karo"),
 * and common speech-to-text slips.
 */
object Lang {

    private val fillers = Regex(
        "\\b(?:umm+|uhh*|hmm+|erm|like|basically|actually|just|quickly|real quick|right now|for me|" +
            "bro|bhai|yaar|dude|na|naa|please|pls|plz|kindly|jaldi|zara|thoda)\\b",
        RegexOption.IGNORE_CASE
    )
    private val wake = Regex("^(?:hey |hi |ok |okay )?(?:vajra|vajr|bajra|wajra|vadra)[,.!]?\\s*", RegexOption.IGNORE_CASE)

    /** Hinglish phrases rewritten to English. Order matters: longer phrases first. */
    private val hinglish = listOf(
        "(.+?) ko call karo" to "call $1",
        "(.+?) ko phone karo" to "call $1",
        "(.+?) ko message (?:karo|bhejo|kar do)(?: ki)? (.+)" to "message $1 $2",
        "(.+?) ko (?:bolo|batao) ki (.+)" to "tell $1 that $2",
        "(.+?) (?:kholo|khol do|open karo|chalu karo)" to "open $1",
        "(.+?) (?:band karo|band kar do|close karo)" to "close $1",
        "(.+?) (?:dhundo|search karo|dhoondo)" to "search for $1",
        "(.+?) (?:bajao|chalao|play karo)" to "play $1",
        "(?:peeche|wapas) (?:jao|chalo)" to "go back",
        "home (?:pe|par) jao" to "go home",
        "(?:torch|flash ?light) (?:on|chalu) karo" to "turn on the flashlight",
        "(?:torch|flash ?light) (?:off|band) karo" to "turn off the flashlight",
        "awaaz (?:badhao|tez karo)" to "volume up",
        "awaaz (?:kam karo|dheere karo)" to "volume down",
        "(\\d+) baje (?:ka )?alarm (?:lagao|laga do|set karo)" to "set an alarm for $1",
        "(?:kitne baje hai|time kya hua|time kya hai)" to "what time is it",
        "screenshot (?:lo|le lo|lelo)" to "take a screenshot",
    ).map { (p, r) -> Regex("^$p$", RegexOption.IGNORE_CASE) to r }

    fun normalise(raw: String): String {
        var c = raw.trim().replace(fillers, " ").replace(Regex("\\s+"), " ").trim().trim(',', '.', '!')
        c = c.replace(wake, "").trim()
        for ((re, rep) in hinglish) {
            if (re.matches(c)) { c = re.replace(c, rep); break }
        }
        // Speech-to-text slips
        c = c.replace(Regex("\\bwhat's app\\b|\\bwhats app\\b|\\bwatsapp\\b", RegexOption.IGNORE_CASE), "WhatsApp")
            .replace(Regex("\\byou tube\\b", RegexOption.IGNORE_CASE), "YouTube")
            .replace(Regex("\\bflash light\\b", RegexOption.IGNORE_CASE), "flashlight")
        return c.trim()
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
            ampm.isEmpty() && h in 1..11 && h <= nowHour && !Regex("\\bmorning\\b").containsMatchIn(t) -> h += 12
        }
        return h.coerceIn(0, 23) to min
    }
}
