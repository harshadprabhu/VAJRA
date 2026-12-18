package com.vajra.agent

import org.json.JSONObject

/**
 * The task card (pure, unit-tested): your request turned ONCE into fixed steps, with the exact words to type
 * kept apart from the instructions. After this, nothing re-reads your sentence, and the screen agent may type
 * only the card's texts and search words. That ends "my message typed as a command" and "my command typed
 * as a message".
 */
object TaskCard {
    data class Step(val action: String, val app: String, val target: String, val text: String, val search: String, val language: String)
    data class Card(val steps: List<Step>) {
        /** Everything the agent may type: exact texts, search words, names. */
        val typeable: List<String> get() = steps.flatMap { listOf(it.text, it.search, it.target) }.filter { it.isNotBlank() }
        val hasText: Boolean get() = steps.any { it.text.isNotBlank() }
        fun describe(): String = steps.mapIndexed { i, s ->
            "${i + 1}. ${s.action}" + (if (s.app.isNotBlank()) " in ${s.app}" else "") + (if (s.target.isNotBlank()) " | who/what: ${s.target}" else "") +
                (if (s.search.isNotBlank()) " | search for: \"${s.search}\"" else "") +
                (if (s.text.isNotBlank()) " | exact text to type: \"${s.text}\"" else "") + (if (s.language.isNotBlank()) " | language: ${s.language}" else "")
        }.joinToString("\n")
    }

    const val PROMPT = "Turn the user's phone request into a task card. Reply with JSON only, no other words:\n" +
        "{\"steps\":[{\"action\":\"<short verb phrase, e.g. send message, set alarm, erase>\",\"app\":\"<app name or empty>\"," +
        "\"target\":\"<person, place or thing it is about, or empty>\",\"search\":\"<words to search for, or empty>\"," +
        "\"text\":\"<the exact words to type or send, or empty>\",\"language\":\"<language for text, or empty>\"}]}\n" +
        "Rules: text holds ONLY the words meant to be typed or sent, copied exactly as the user said them (no 'tell him', " +
        "no instructions); if the user asked for another language, put the translated words in text and name the language. " +
        "If the user asked you to write something (a prompt, post, email), write it in full in text. " +
        "Keep every name, date and number exactly. One step per thing the user asked for, in their order. Add nothing they didn't ask."

    /** Worth a card: there are words to type or send, or several things to do. */
    fun needed(goal: String): Boolean =
        Regex("\\b(?:tell|message|msg|text|send|write|type|reply|post|email|mail|comment|caption|note|search|bolo|likho|bhejo|and then|then)\\b",
            RegexOption.IGNORE_CASE).containsMatchIn(goal)

    fun parse(reply: String): Card? {
        val json = reply.substringAfter('{', "").let { if (it.isEmpty()) return null else "{$it" }.substringBeforeLast('}') + "}"
        val o = try { JSONObject(json) } catch (_: Exception) { return null }
        val arr = o.optJSONArray("steps") ?: return null
        val steps = (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            Step(s.optString("action").trim(), s.optString("app").trim(), s.optString("target").trim(),
                s.optString("text").trim(), s.optString("search").trim(), s.optString("language").trim())
        }.filter { it.action.isNotBlank() }
        return if (steps.isEmpty()) null else Card(steps)
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /**
     * May the agent type this? Yes if it is (part of) one of the card's texts, search words or names, or
     * one of those is part of it. Short words (a single letter, digits for a PIN-less field) always pass.
     */
    fun allows(card: Card, typed: String): Boolean {
        val t = norm(typed)
        if (t.length <= 2) return true
        return card.typeable.map { norm(it) }.any { it.isNotEmpty() && (it.contains(t) || t.contains(it)) }
    }
}
