package com.vajra.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Your own UI-Venus-2 server (server/venus_modal.py), set up in the "Other server" slot with a model name that
 * contains "venus". Screenshots go only to that server. It sleeps when idle; [wake] starts it when you begin
 * speaking, so it's usually up by the time the first step needs it.
 */
object Venus {
    fun active(prefs: Prefs): Boolean =
        prefs.usable(Providers.CUSTOM) && prefs.modelFor(Providers.CUSTOM).contains("venus", ignoreCase = true)

    private fun base(prefs: Prefs) = prefs.baseUrl.trim().trimEnd('/')

    @Volatile private var wokenAt = 0L
    @Volatile var conn: HttpURLConnection? = null

    /** Knocks on the server's door (a cheap /models call) so a sleeping GPU starts loading now. */
    fun wake(prefs: Prefs) {
        if (!active(prefs)) return
        val now = System.currentTimeMillis()
        if (now - wokenAt < 60_000) return
        wokenAt = now
        Thread {
            try {
                val c = URL(base(prefs) + "/models").openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 240_000
                c.setRequestProperty("Authorization", "Bearer " + prefs.keyFor(Providers.CUSTOM))
                val t = System.currentTimeMillis()
                val code = c.responseCode
                c.disconnect()
                LogBus.log("UI-Venus server answered in ${System.currentTimeMillis() - t} ms (HTTP $code)")
            } catch (e: Exception) { LogBus.log("UI-Venus wake: ${e.message?.take(60)}") }
        }.apply { name = "venus-wake" }.start()
    }

    /** One step: the conversation so far + this screenshot -> the model's reply (think + action). */
    fun step(prefs: Prefs, messages: JSONArray, screenshotB64: String, note: String): String {
        val msgs = JSONArray(messages.toString())
        msgs.put(JSONObject().put("role", "user").put("content", JSONArray()
            .put(JSONObject().put("type", "text").put("text", (if (note.isNotBlank()) "$note\n" else "") + "Current Screenshot:\n"))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$screenshotB64")))))
        val body = JSONObject()
            .put("model", prefs.modelFor(Providers.CUSTOM).ifBlank { "ui-venus" })
            .put("messages", msgs).put("temperature", 0.6).put("max_tokens", 2048)
            .put("repetition_penalty", 1.05).put("frequency_penalty", 0.3)
        val c = URL(base(prefs) + "/chat/completions").openConnection() as HttpURLConnection
        conn = c
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 15_000; c.readTimeout = 240_000 // a sleeping server takes a minute or two to wake
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Authorization", "Bearer " + prefs.keyFor(Providers.CUSTOM))
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) throw LlmClient.AiError("UI-Venus server: HTTP $code ${text.take(120)}", code, code == 429 || code >= 500)
            val msg = JSONObject(text).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message") ?: return ""
            val content = msg.optString("content")
            // With vLLM's reasoning parser the <think> part comes separately; the action stays in content.
            return if (content.contains("<action>") || content.contains("(")) content else msg.optString("reasoning_content") + "\n" + content
        } finally { conn = null; c.disconnect() }
    }
}
