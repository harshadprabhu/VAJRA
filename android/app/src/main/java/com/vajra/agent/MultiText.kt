package com.vajra.agent

import org.json.JSONObject

/**
 * The planner for long requests across several apps (pure, unit-tested). Gemini (or whichever AI plans) is called
 * ONCE: it splits what you said into simple steps written in words Vajra's own rules already understand, labels each
 * one with the cheapest way to do it, and names any result a later step needs ({route}). Vajra then runs each step
 * cheapest first: shortcut/instant rules → a remembered path → the screen agent only for what nothing else knows.
 */
object MultiText {
    enum class Kind { SHORTCUT, MAP, LEARNED, EYES, READ }

    data class Step(val say: String, val kind: Kind, val out: String, val money: Boolean)

    const val PROMPT = "Split the user's phone request into steps for Vajra, a phone assistant. Reply with JSON only:\n" +
        "{\"steps\":[{\"say\":\"<one simple command>\",\"kind\":\"shortcut|map|learned|eyes|read\",\"out\":\"<name or empty>\",\"money\":false}]}\n" +
        "Write each step as ONE short command in these forms when they fit (Vajra does these instantly):\n" +
        "open <app> | directions from <place> to <place> | how far is <place> | send whatsapp message to <name> saying <exact text> | " +
        "send sms to <name> saying <exact text> | call <name> | set an alarm for <time> [tomorrow] | set a timer for <duration> | " +
        "remind me to <thing> at <time> | search youtube for <words> | play <song> on spotify | search google for <words> | " +
        "turn on|off wifi|bluetooth|torch|dark mode|do not disturb | set brightness to <n>% | set volume to <n>% | " +
        "open <setting> settings | add <thing> to my shopping list | search the web for <words> | take a screenshot | " +
        "pay <name> <amount> rupees on <gpay|phonepe|paytm>.\n" +
        "kind: shortcut = one of the forms above; map = a known app's screens (settings pages, menus); learned = a routine task; " +
        "eyes = anything else (unknown apps, games, reading a page); read = look at the screen and note one fact for later steps.\n" +
        "A read step's say is the question (e.g. \"what is the travel time and route shown\") and its out names the answer (e.g. route). " +
        "Later steps use it as {route}.\n" +
        "Rules: keep every name, number, time and the user's own words exactly; do time arithmetic yourself (an hour before 10:30 is 9:30); " +
        "money=true for any payment or money transfer; one step per thing asked, in the user's order; add nothing they didn't ask."

    /** Worth planning: several things asked for in one breath (not one simple command). */
    fun worth(command: String): Boolean {
        val c = command.lowercase()
        val joins = Regex("\\b(?:and then|then|after that|also|and also|aur|phir|uske baad)\\b").findAll(c).count()
        val verbs = Regex("\\b(?:send|message|whatsapp|text|call|set|find|search|open|play|pay|book|order|calculate|check|tell|share|remind|navigate|turn)\\b")
            .findAll(c).count()
        if (!(joins >= 1 && verbs >= 2 || verbs >= 3)) return false
        // One request an instant rule fully understands ("send a whatsapp message to Prajwal saying I'll be late" has three
        // "verbs") needs no planning call: that call cost ~8 s on the free Gemini key before the message even started.
        val plan = Router.plan(command)
        return !(plan.size == 1 && !plan[0].startsWith("model:") && !plan[0].startsWith("maybe:") && plan[0] != "question" &&
            !plan[0].startsWith("session:") &&
            // a message that may have swallowed a later command ("... saying hi then open maps") still gets planned
            !Regex("\\b(?:then|and then|after that|and also)\\b").containsMatchIn(plan[0]))
    }

    fun parse(reply: String): List<Step>? {
        val start = reply.indexOf('{'); val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val o = try { JSONObject(reply.substring(start, end + 1)) } catch (_: Exception) { return null }
        val arr = o.optJSONArray("steps") ?: return null
        val steps = (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            val say = s.optString("say").trim()
            if (say.isEmpty()) return@mapNotNull null
            val kind = when (s.optString("kind").lowercase()) {
                "shortcut" -> Kind.SHORTCUT; "map" -> Kind.MAP; "learned" -> Kind.LEARNED; "read" -> Kind.READ; else -> Kind.EYES
            }
            Step(say, kind, s.optString("out").trim().trim('{', '}'), s.optBoolean("money", false) || moneyWords(say))
        }
        return steps.ifEmpty { null }
    }

    private val MONEY = Regex("\\b(?:pay|payment|upi|transfer|send money|rupees?|rs\\.?|inr|gpay|google pay|phonepe|paytm|bhim)\\b|₹", RegexOption.IGNORE_CASE)
    fun moneyWords(s: String) = MONEY.containsMatchIn(s)

    /** {route} → the answer a read step found. Unknown names stay as they are (the step will say what's missing). */
    fun fill(say: String, outs: Map<String, String>): String =
        Regex("\\{(\\w+)\\}").replace(say) { m -> outs[m.groupValues[1]] ?: m.value }

    /** Did this step's result admit it didn't really do the job ("Opened Bluetooth settings, but I couldn't flip...")? */
    fun failed(r: String): Boolean = Regex("^(?:failed|I couldn't|I can't|I'm stuck|Stopped|Cancelled|Okay, I stopped|Question:|Sorry)|\\bbut I couldn't\\b|\\bcouldn't find\\b|\\bnot shown\\b",
        RegexOption.IGNORE_CASE).containsMatchIn(r.trim())

    /** A short, honest spoken summary of the whole plan's outcome. */
    fun summary(results: List<Pair<Step, String>>): String {
        val failed = results.firstOrNull { (_, r) -> failed(r) }
        val done = results.takeWhile { it !== failed }
        val parts = done.map { (s, r) -> if (s.kind == Kind.READ) r.take(80) else s.say.take(60) }
        return when {
            failed == null -> "Done: " + parts.joinToString("; ") + "."
            done.isEmpty() -> "I couldn't do \"${failed.first.say}\": ${failed.second.take(100)}"
            else -> "Done: " + parts.joinToString("; ") + ". Then \"${failed.first.say}\" didn't work: ${failed.second.take(80)}"
        }
    }
}

/**
 * Spoken approvals and spoken PINs (pure, unit-tested). Money needs the word "approve" (or an equally clear
 * "yes, send it" / "haan bhejo"): a stray "ok" or "yeah" never moves money. Everything else accepts the usual yes/no.
 */
object Voice {
    private val YES = Regex("^(?:yes|yeah|yep|yup|ok|okay|sure|go ahead|do it|send|send it|allow|confirm|approve|approved|haan|ha|haa|theek hai|kar do|bhej do)\\b")
    private val NO = Regex("^(?:no|nope|nah|cancel|don't|do not|deny|stop|reject|nahi|mat|ruk|ruko|mat bhejo)\\b")
    private val MONEY_YES = Regex("^(?:i )?(?:approve|approved)\\b|^yes,? (?:approve|send it|pay|send the money|pay it)\\b|^(?:pay it|send the money)\\b|^haan,? (?:bhej do|bhejo|pay kar do)\\b")

    /** true = go ahead, false = stop, null = not an answer (for money: ask again for "approve"). */
    fun answer(said: String, money: Boolean): Boolean? {
        val l = said.lowercase().trim().trim('.', '!', ',', '?')
        if (NO.containsMatchIn(l)) return false
        return if (money) (if (MONEY_YES.containsMatchIn(l)) true else null) else if (YES.containsMatchIn(l)) true else null
    }

    private val WORDS = mapOf(
        "zero" to '0', "oh" to '0', "o" to '0', "one" to '1', "won" to '1', "two" to '2', "to" to '2', "too" to '2', "three" to '3',
        "four" to '4', "for" to '4', "five" to '5', "six" to '6', "seven" to '7', "eight" to '8', "ate" to '8', "nine" to '9',
        "shunya" to '0', "ek" to '1', "do" to '2', "teen" to '3', "char" to '4', "chaar" to '4', "paanch" to '5', "panch" to '5',
        "chhe" to '6', "che" to '6', "saat" to '7', "aath" to '8', "nau" to '9', "nao" to '9',
    )

    /** "one two three four" / "1 2 3 4" / "ek do teen char" / "double five" → "1234" (digits only; null if not a PIN). */
    fun digits(said: String): CharArray? {
        val out = StringBuilder()
        var repeat = 1
        for (w in said.lowercase().replace(Regex("[^a-z0-9 ]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }) {
            when {
                w == "double" -> { repeat = 2; continue }
                w == "triple" -> { repeat = 3; continue }
                w.all { it.isDigit() } -> w.forEach { c -> repeat(repeat) { out.append(c) }; repeat = 1 }
                WORDS.containsKey(w) -> { repeat(repeat) { out.append(WORDS.getValue(w)) }; repeat = 1 }
                else -> {} // "my pin is", "it's": ignored
            }
        }
        val r = out.toString()
        return if (r.length in 4..6) r.toCharArray() else null
    }

    /** Is this screen asking for a PIN / passcode on a number pad? (labels on screen, lower-case). */
    fun pinScreen(screenText: String, labels: Collection<String>): Boolean {
        val asks = Regex("\\b(?:enter|type)?\\s*(?:upi )?(?:pin|mpin|passcode|4[- ]digit|6[- ]digit)\\b", RegexOption.IGNORE_CASE).containsMatchIn(screenText)
        val keys = labels.count { it.trim().length == 1 && it.trim()[0].isDigit() }
        return asks && keys >= 9
    }
}
