package com.vajra.agent

/**
 * Reads a request by its grammar (pure, unit-tested in NluCorpus [grammar]). Harshad, Dec 19 2026: "it should know what is
 * the verb and the noun, what action it has to do and to what, and direct and indirect speech". A request splits into:
 *  - the action (verb), mapped to what the hand does: tap, long press, type, erase, drag, swipe...
 *  - the object (noun phrase): the thing on screen it's done to
 *  - modifiers: where / how / how many ("to the bin", "down", "twice", "a little")
 *  - the words to write, if any, and whether they are DIRECT (said or quoted: sent as they are) or INDIRECT (reported:
 *    "tell him that I'm late", "ask if she's free": rewritten as a message).
 * English puts the verb first ("erase the drawing"); Hinglish often puts it last ("isko mita do", "file ko folder mein le
 * jao"). The erase example: verb=erase, object=the drawing -> a canvas action, never typing.
 */
object Grammar {
    enum class Op { TAP, LONG_PRESS, DOUBLE_TAP, SELECT, TYPE, ERASE, DELETE, DRAG, SWIPE, SCROLL, ZOOM, RESIZE, DRAW, COLOUR, UNDO,
        COPY, OPEN, SEND, CALL, SEARCH, SET, OTHER }
    enum class Speech { NONE, DIRECT, INDIRECT }

    data class Parts(val verb: String, val op: Op, val obj: String, val mods: List<String>, val words: String, val speech: Speech) {
        /** Does this request ask for words to be written somewhere? */
        val writes: Boolean get() = words.isNotBlank() && op in setOf(Op.TYPE, Op.SEND, Op.SEARCH)
        /** A hand action on the screen where typing would be wrong ("erase it", "drag the box", "select this photo"). */
        val gesture: Boolean get() = op in GESTURES && words.isBlank()

        fun describe(): String = buildString {
            append("action=").append(verb).append(" (").append(op.name.lowercase().replace('_', ' ')).append(")")
            if (obj.isNotBlank()) append(", object=").append(obj)
            if (mods.isNotEmpty()) append(", where/how=").append(mods.joinToString("; "))
            append(", words to type: ").append(if (words.isBlank()) "none" else "\"$words\" (${speech.name.lowercase()})")
        }
    }

    val GESTURES = setOf(Op.TAP, Op.LONG_PRESS, Op.DOUBLE_TAP, Op.SELECT, Op.ERASE, Op.DELETE, Op.DRAG, Op.SWIPE, Op.SCROLL, Op.ZOOM,
        Op.RESIZE, Op.DRAW, Op.COLOUR, Op.UNDO, Op.COPY)

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    /** English verbs (longest first) -> operation. */
    private val EN = listOf(
        "long press" to Op.LONG_PRESS, "long-press" to Op.LONG_PRESS, "press and hold" to Op.LONG_PRESS, "hold down" to Op.LONG_PRESS,
        "double tap" to Op.DOUBLE_TAP, "double-tap" to Op.DOUBLE_TAP, "double click" to Op.DOUBLE_TAP,
        "rub out" to Op.ERASE, "wipe out" to Op.ERASE, "clear" to Op.ERASE, "erase" to Op.ERASE, "rub" to Op.ERASE, "wipe" to Op.ERASE,
        "make it bigger" to Op.RESIZE, "make it smaller" to Op.RESIZE, "resize" to Op.RESIZE, "enlarge" to Op.RESIZE, "shrink" to Op.RESIZE,
        "zoom in" to Op.ZOOM, "zoom out" to Op.ZOOM, "zoom" to Op.ZOOM, "pinch" to Op.ZOOM,
        "drag" to Op.DRAG, "move" to Op.DRAG, "drop" to Op.DRAG, "shift" to Op.DRAG, "slide" to Op.DRAG, "place" to Op.DRAG,
        "swipe" to Op.SWIPE, "flick" to Op.SWIPE, "scroll" to Op.SCROLL,
        "draw" to Op.DRAW, "sketch" to Op.DRAW, "trace" to Op.DRAW,
        "colour" to Op.COLOUR, "color" to Op.COLOUR, "paint" to Op.COLOUR, "shade" to Op.COLOUR, "highlight" to Op.COLOUR,
        "undo" to Op.UNDO, "redo" to Op.UNDO,
        "delete" to Op.DELETE, "remove" to Op.DELETE, "discard" to Op.DELETE, "get rid of" to Op.DELETE,
        "select" to Op.SELECT, "copy" to Op.COPY,
        "tap" to Op.TAP, "click" to Op.TAP, "press" to Op.TAP, "hit" to Op.TAP, "touch" to Op.TAP,
        "fill in" to Op.TYPE, "type" to Op.TYPE, "write" to Op.TYPE, "enter" to Op.TYPE,
        "open" to Op.OPEN, "launch" to Op.OPEN, "go to" to Op.OPEN,
        "send" to Op.SEND, "message" to Op.SEND, "text" to Op.SEND, "whatsapp" to Op.SEND, "tell" to Op.SEND, "reply" to Op.SEND,
        "ask" to Op.SEND, "let" to Op.SEND,
        "call" to Op.CALL, "dial" to Op.CALL, "ring" to Op.CALL,
        "search for" to Op.SEARCH, "search" to Op.SEARCH, "look up" to Op.SEARCH, "google" to Op.SEARCH, "find" to Op.SEARCH,
        "set" to Op.SET, "turn" to Op.SET, "switch" to Op.SET,
    )

    /** Hinglish verbs that come LAST ("isko mita do") -> operation; "<english verb> karo" uses the English verb. */
    private val HI = listOf(
        "lamba dabao" to Op.LONG_PRESS, "lamba daba do" to Op.LONG_PRESS, "dabaye rakho" to Op.LONG_PRESS,
        "do baar dabao" to Op.DOUBLE_TAP,
        "mita do" to Op.ERASE, "mitao" to Op.ERASE, "mita de" to Op.ERASE, "saaf karo" to Op.ERASE, "saaf kar do" to Op.ERASE,
        "hata do" to Op.DELETE, "hatao" to Op.DELETE,
        "le jao" to Op.DRAG, "le ja" to Op.DRAG, "khiskao" to Op.DRAG, "sarkao" to Op.DRAG, "rakh do" to Op.DRAG,
        "bada karo" to Op.RESIZE, "bada kar do" to Op.RESIZE, "chhota karo" to Op.RESIZE, "chota karo" to Op.RESIZE,
        "dabao" to Op.TAP, "daba do" to Op.TAP,
        "likho" to Op.TYPE, "likh do" to Op.TYPE,
        "kholo" to Op.OPEN, "khol do" to Op.OPEN,
        "bhejo" to Op.SEND, "bhej do" to Op.SEND, "bolo" to Op.SEND, "batao" to Op.SEND,
        "dhundo" to Op.SEARCH, "dhoondo" to Op.SEARCH, "khojo" to Op.SEARCH,
        "rang do" to Op.COLOUR, "banao" to Op.DRAW, "bana do" to Op.DRAW,
    )

    private val MOD = re("\\b(?:to|into|onto|on|in|from|at|towards?|under|over|next to|above|below|beside|near) (?:the |my |this |that )?[\\p{L}\\d ]{1,30}?(?= (?:to|into|onto|on|in|from|at|twice|thrice|slowly|fast)\\b|$)" +
        "|\\b(?:up|down|left|right|twice|thrice|once|again|\\d+ times|a little|a bit|slowly|fast|all the way|to the (?:top|bottom|end|start))\\b")
    private val HI_MOD = re("\\b[\\p{L}\\d ]{1,25}? (?:mein|me|par|pe|tak|se)\\b|\\b(?:upar|neeche|niche|left|right|side)(?: side)?\\b")

    fun parse(raw: String): Parts? {
        val c = raw.trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
        if (c.isEmpty()) return null
        // Direct speech: words in quotes are written exactly as they are.
        val quoted = Regex("[\"“]([^\"”]+)[\"”]").find(c)?.groupValues?.get(1)
        val lc = c.lowercase()

        // Hinglish, verb last: "<object> ko <where> <verb>" / "<object> <verb>"
        HI.firstOrNull { (v, _) -> lc.endsWith(" $v") || lc == v }?.let { (v, op) ->
            val body = c.dropLast(v.length).trim()
            val (obj, mods) = hiSplit(body)
            return Parts(v, op, obj, mods, quoted.orEmpty(), if (quoted != null) Speech.DIRECT else Speech.NONE)
        }
        re("^(.+?) (\\p{L}+) (?:karo|kar do|kardo|kariye|kar)$").matchEntire(c)?.let { m ->
            val v = m.groupValues[2].lowercase()
            EN.firstOrNull { it.first == v }?.let { (_, op) ->
                val (obj, mods) = hiSplit(m.groupValues[1])
                return Parts(v, op, obj, mods, quoted.orEmpty(), if (quoted != null) Speech.DIRECT else Speech.NONE)
            }
        }

        // English, verb first
        val (verb, op) = EN.firstOrNull { (v, _) -> lc == v || lc.startsWith("$v ") } ?: return null
        var rest = c.drop(verb.length).trim()
        var words = quoted.orEmpty()
        var speech = if (quoted != null) Speech.DIRECT else Speech.NONE
        if (op == Op.SEND) {
            // "saying X" / ": X" -> said as is (direct); "that he...", "to bring...", "if/whether ..." -> reported (indirect).
            re("^(.+?)(?: saying|:|,) (.+)$").matchEntire(rest)?.let { m -> if (words.isEmpty()) { words = m.groupValues[2]; speech = Speech.DIRECT }; rest = m.groupValues[1] }
                ?: re("^(.+?) (that|to|if|whether|about) (.+)$").matchEntire(rest)?.let { m ->
                    if (words.isEmpty()) {
                        words = m.groupValues[3]
                        speech = if (m.groupValues[2] == "that" && !re("^(?:he|she|they|it|we|you)\\b").containsMatchIn(words)) Speech.DIRECT else Speech.INDIRECT
                    }
                    rest = m.groupValues[1]
                }
        } else if (op == Op.TYPE || op == Op.SEARCH) {
            // "type hello in the search box" -> words "hello", where "in the search box"
            if (words.isEmpty()) {
                val m = re("^(.+?) (?:in|into|on) (?:the |this )?([\\p{L} ]{1,25}(?:box|field|bar))$").matchEntire(rest)
                words = (m?.groupValues?.get(1) ?: rest.removePrefix("for ")).trim()
                speech = if (words.isNotEmpty()) Speech.DIRECT else Speech.NONE
                rest = m?.let { "in the " + it.groupValues[2] } ?: ""
            }
        }
        val mods = MOD.findAll(rest).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        var obj = rest
        for (m in mods) obj = obj.replace(m, " ")
        obj = obj.replace(Regex("\\s+"), " ").trim()
        if (quoted != null) obj = obj.replace(Regex("[\"“][^\"”]*[\"”]"), "").trim()
        return Parts(verb, op, obj, mods, words.trim(), speech)
    }

    private fun hiSplit(body: String): Pair<String, List<String>> {
        val b = body.replace(re("^(?:is|iss|isko|ise|isse|yeh|ye|is wale|is waale)\\b"), "this").trim()
        val objPart = b.substringBefore(" ko ", b)
        val after = if (" ko " in b) b.substringAfter(" ko ") else ""
        val mods = (HI_MOD.findAll(after).map { it.value.trim() } + if (after.isNotBlank() && HI_MOD.find(after) == null) sequenceOf(after.trim()) else emptySequence()).toList()
        return objPart.removeSuffix(" ko").trim().ifEmpty { "this" } to mods
    }
}
