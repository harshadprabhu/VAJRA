package com.vajra.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Talks to the Vajra model server (OpenAI-compatible API). */
class LlmClient(private val prefs: Prefs) {

    /** Sends one system + user message and returns the model's reply text. */
    fun chat(system: String, user: String): String {
        val body = JSONObject()
            .put("model", prefs.model)
            .put("temperature", 0.2)
            .put("max_tokens", 400)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
            // Qwen3: skip the slow "thinking" phase.
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))

        val conn = URL("${prefs.baseUrl}/chat/completions").openConnection() as HttpURLConnection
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
}
