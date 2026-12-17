package com.vajra.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Talks to the Vajra model server (OpenAI-compatible API). */
class LlmClient(private val prefs: Prefs) {

    /**
     * Sends one system + user message (and a screenshot, only if given) and returns the reply.
     * Works with our own server and with Google's free Gemini API (OpenAI-compatible).
     */
    fun chat(system: String, user: String, imagePath: String? = null): String {
        val userContent: Any = if (imagePath == null) user else JSONArray()
            .put(JSONObject().put("type", "text").put("text", user))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url",
                "data:image/jpeg;base64," + android.util.Base64.encodeToString(java.io.File(imagePath).readBytes(), android.util.Base64.NO_WRAP))))
        val body = JSONObject()
            .put("model", prefs.model)
            .put("temperature", 0.2)
            .put("max_tokens", 600)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", userContent))
            )
        // Fast answers: Qwen3 skips its "thinking" phase; Gemini thinks only a little.
        if (prefs.model.contains("qwen", true)) body.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        if (prefs.model.contains("gemini", true)) body.put("reasoning_effort", "low")

        val conn = URL("${prefs.baseUrl.trimEnd('/')}/chat/completions").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 30_000
            conn.readTimeout = 180_000 // first request may wait for the GPU to start
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer ${prefs.apiKey}")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw RuntimeException("Server error $code: ${text.take(200)}")
            }
            return JSONObject(text)
                .getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").optString("content", "")
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Streams the reply (OpenAI-style server-sent events): onText gets each new piece as it arrives.
     * Works with Gemini's and most hosted providers' OpenAI-compatible endpoints.
     */
    fun stream(system: String, user: String, imagePath: String? = null, onText: (String) -> Unit): String {
        val userContent: Any = if (imagePath == null) user else JSONArray()
            .put(JSONObject().put("type", "text").put("text", user))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url",
                "data:image/jpeg;base64," + android.util.Base64.encodeToString(java.io.File(imagePath).readBytes(), android.util.Base64.NO_WRAP))))
        val body = JSONObject()
            .put("model", prefs.model).put("temperature", 0.2).put("max_tokens", 400).put("stream", true)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", userContent)))
        if (prefs.model.contains("qwen", true)) body.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        if (prefs.model.contains("gemini", true)) body.put("reasoning_effort", "low")
        val conn = URL("${prefs.baseUrl.trimEnd('/')}/chat/completions").openConnection() as HttpURLConnection
        val full = StringBuilder()
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20_000
            conn.readTimeout = 120_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "text/event-stream")
            conn.setRequestProperty("Authorization", "Bearer ${prefs.apiKey}")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw RuntimeException("Server error $code: ${conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(200)}")
            }
            conn.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val piece = try {
                        JSONObject(data).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optString("content", "").orEmpty()
                    } catch (_: Exception) { "" }
                    if (piece.isNotEmpty()) { full.append(piece); onText(piece) }
                }
            }
            return full.toString()
        } finally {
            conn.disconnect()
        }
    }
}
