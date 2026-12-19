package com.vajra.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * Vajra Live's language with Gemini's Live API (pure, unit-tested): the session setup, the phone tools the
 * model can call, and reading what the server sends. One live session hears you, sees the screen, speaks,
 * and acts through these tools: one brain, no separate speech-to-text or planner in between.
 */
object LiveText {
    const val URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    /** Newest first; if the first isn't available on the key, the next is tried. */
    val MODELS = listOf("gemini-4-live", "gemini-3.8-live")

    /**
     * The voice only listens and speaks; a separate action-only agent does the work on the screen (one tool:
     * do_task). Before, the voice model also tapped and typed itself, lost track of what it had done, and
     * repeated itself (Harshad, Dec 18 2026).
     */
    const val PROMPT = "You are the voice of Vajra, a phone assistant for people who can't use their hands. You hear the user live " +
        "and speak to them. You do NOT see the screen and you do NOT tap: a separate agent does every action on the phone.\n" +
        "For anything to be done on the phone (open, send, search, type, write, call, play, change a setting, read the screen...), " +
        "call do_task ONCE with the user's complete request in their own words, resolving 'it/that/him' from the conversation " +
        "and keeping every detail (names, the exact message, language, dates). Do not call it again for the same request.\n" +
        "While do_task runs, say nothing. When it returns, tell the user the result in ONE short sentence and stop. " +
        "Never repeat what you already said. Say it's done ONLY if the result says \"Checked on screen\" or plainly reports it done; " +
        "if the result says \"Not done yet\", tell the user exactly what isn't done (never say it worked) and ask if you should try again; " +
        "on their yes call do_task ONCE more with only the missing part. " +
        "If the result is a question, ask the user that question, then call do_task " +
        "with the original request plus their answer.\n" +
        "For questions that need nothing done on the phone, answer briefly yourself. " +
        "The user speaks Indian English, Hindi, Hinglish or other Indian languages; reply in the language they use. " +
        "If what you hear is not said to you (a video's dialogue, music, people talking to each other), ignore it and say nothing."

    private fun fn(name: String, desc: String, vararg params: Triple<String, String, String>, required: List<String> = emptyList()) =
        JSONObject().put("name", name).put("description", desc).apply {
            if (params.isNotEmpty()) put("parameters", JSONObject().put("type", "OBJECT")
                .put("properties", JSONObject().apply { params.forEach { (n, t, d) -> put(n, JSONObject().put("type", t).put("description", d)) } })
                .put("required", JSONArray(required)))
        }

    fun namesNote(names: List<String>): String {
        val n = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(300)
        if (n.isEmpty()) return ""
        return "\n\nNames saved on this phone (people and apps). When the user says a name that sounds like one of these, write it " +
            "in the task exactly as saved here: " + n.joinToString(", ")
    }

    fun tools(): JSONArray = JSONArray().put(JSONObject().put("functionDeclarations", JSONArray()
        .put(fn("do_task", "Do something on the user's phone (any app or web page). Returns what happened, or a question for the user.",
            Triple("task", "STRING", "the user's complete request in their words, with every detail"), required = listOf("task")))))

    /**
     * [names] = the user's contact and app names (favourites first). Live's own transcription has no word hints, so it
     * heard "Rajwal" for a saved "Prajwal" and the task named nobody; with the names in its instructions it writes the
     * person as saved.
     */
    fun setup(model: String, handle: String?, names: List<String> = emptyList()): String = JSONObject().put("setup", JSONObject()
        .put("model", "models/$model")
        .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")))
        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", PROMPT + namesNote(names)))))
        .put("tools", tools())
        .put("inputAudioTranscription", JSONObject())
        .put("outputAudioTranscription", JSONObject())
        .put("sessionResumption", JSONObject().apply { if (handle != null) put("handle", handle) })
        .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
    ).toString()

    /** A text turn from Vajra itself (not the user), e.g. a reminder to actually act. */
    fun note(text: String): String = JSONObject().put("clientContent", JSONObject()
        .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
        .put("turnComplete", true)).toString()

    fun audio(b64: String): String = JSONObject().put("realtimeInput", JSONObject()
        .put("audio", JSONObject().put("data", b64).put("mimeType", "audio/pcm;rate=16000"))).toString()

    fun picture(b64: String): String = JSONObject().put("realtimeInput", JSONObject()
        .put("video", JSONObject().put("data", b64).put("mimeType", "image/jpeg"))).toString()

    /** Only links that show something: web pages and map places. Never pay, call, message or app-internal links. */
    fun safeUrl(u: String): Boolean {
        if (u.length > 600) return false
        val m = Regex("^(https?)://([^/?#]+)", RegexOption.IGNORE_CASE).find(u) ?: return u.startsWith("geo:", true)
        val host = m.groupValues[2].lowercase()
        if (Regex("(?:^|\\.)(?:wa\\.me|whatsapp\\.com|t\\.me|telegram\\.me|paypal\\.com|paytm\\.com|phonepe\\.com|razorpay\\.com)$").containsMatchIn(host)) return false
        if (Regex("[?&](?:text|body|message|amount|pay|upi)=", RegexOption.IGNORE_CASE).containsMatchIn(u)) return false
        return !host.contains('@')
    }

    data class Call(val id: String, val name: String, val args: JSONObject)
    data class Result(val id: String, val name: String, val text: String)

    fun toolResponse(results: List<Result>): String = JSONObject().put("toolResponse", JSONObject().put("functionResponses",
        JSONArray().apply { results.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("response", JSONObject().put("result", it.text))) } })).toString()

    sealed class Event {
        object Ready : Event()
        data class Speech(val pcm24kB64: String) : Event()
        data class Heard(val text: String) : Event()
        data class Said(val text: String) : Event()
        object Interrupted : Event()
        object TurnDone : Event()
        data class Tools(val calls: List<Call>) : Event()
        data class Cancel(val ids: List<String>) : Event()
        data class GoingAway(val timeLeft: String) : Event()
        data class Handle(val handle: String) : Event()
    }

    /** One message from the server -> what happened, in order. */
    fun read(json: String): List<Event> {
        val o = try { JSONObject(json) } catch (_: Exception) { return emptyList() }
        val out = ArrayList<Event>()
        if (o.has("setupComplete")) out.add(Event.Ready)
        o.optJSONObject("serverContent")?.let { sc ->
            sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { out.add(Event.Heard(it)) }
            sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { out.add(Event.Said(it)) }
            sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    p.optJSONObject("inlineData")?.let { d -> if (d.optString("mimeType").startsWith("audio")) out.add(Event.Speech(d.optString("data"))) }
                }
            }
            if (sc.optBoolean("interrupted")) out.add(Event.Interrupted)
            if (sc.optBoolean("turnComplete")) out.add(Event.TurnDone)
        }
        o.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { fc ->
            out.add(Event.Tools((0 until fc.length()).mapNotNull { fc.optJSONObject(it) }.map {
                Call(it.optString("id"), it.optString("name"), it.optJSONObject("args") ?: JSONObject())
            }))
        }
        o.optJSONObject("toolCallCancellation")?.optJSONArray("ids")?.let { ids -> out.add(Event.Cancel((0 until ids.length()).map { ids.optString(it) })) }
        o.optJSONObject("goAway")?.let { out.add(Event.GoingAway(it.optString("timeLeft"))) }
        o.optJSONObject("sessionResumptionUpdate")?.let { u ->
            if (u.optBoolean("resumable", true)) u.optString("newHandle").takeIf { it.isNotBlank() }?.let { out.add(Event.Handle(it)) }
        }
        return out
    }
}
