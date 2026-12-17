package com.vajra.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Talks to whichever cloud AI the person chose (see [Providers]):
 * OpenAI-style chat (Vajra Free, Gemini, OpenRouter, other servers), Claude's Messages API,
 * or the Responses API with a "Sign in with ChatGPT" token. Every reply streams.
 */
class LlmClient(private val prefs: Prefs) {
    // Set per call. Swarm mode gives each AI its own LlmClient, so calls never share this.
    @Volatile private var cancel: Cancel? = null

    /** Sends one system + user message (and a screenshot, only if given) and returns the whole reply. */
    fun chat(system: String, user: String, imagePath: String? = null, provider: String = prefs.provider, maxTokens: Int = 600): String =
        stream(system, user, imagePath, maxTokens = maxTokens, provider = provider) {}

    /** Lets another thread stop a reply mid-way (swarm mode stops the slower AIs). */
    class Cancel {
        @Volatile var cancelled = false
        @Volatile internal var conn: HttpURLConnection? = null
        fun cancel() { cancelled = true; runCatching { conn?.disconnect() } }
    }

    /** Streams the reply: onText gets each new piece as it arrives. Returns the whole reply. */
    fun stream(
        system: String, user: String, imagePath: String? = null, maxTokens: Int = 400,
        provider: String = prefs.provider, cancel: Cancel? = null, onText: (String) -> Unit,
    ): String {
        val p = provider
        this.cancel = cancel
        val image = imagePath?.takeIf { p != Providers.FREE }?.let {
            android.util.Base64.encodeToString(java.io.File(it).readBytes(), android.util.Base64.NO_WRAP)
        }
        return when (p) {
            Providers.CLAUDE -> claude(system, user, image, maxTokens, onText)
            Providers.CHATGPT -> chatgpt(system, user, image, onText)
            else -> openAiStyle(p, system, user, image, maxTokens, onText)
        }
    }

    // --- OpenAI-style /chat/completions (Vajra Free, Gemini, OpenRouter, other servers) ---
    private fun openAiStyle(p: String, system: String, user: String, image: String?, maxTokens: Int, onText: (String) -> Unit): String {
        val model = prefs.modelFor(p)
        val userContent: Any = if (image == null) user else JSONArray()
            .put(JSONObject().put("type", "text").put("text", user))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$image")))
        val body = JSONObject()
            .put("model", model).put("temperature", 0.2).put("max_tokens", maxTokens).put("stream", true)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", userContent)))
        // Fast answers: Qwen3 on our own server skips its "thinking"; Gemini thinks only a little.
        if (p == Providers.CUSTOM && model.contains("qwen", true)) body.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        if (model.contains("gemini", true) && p != Providers.OPENROUTER) body.put("reasoning_effort", "low")
        if (p == Providers.OPENROUTER) body.put("reasoning", JSONObject().put("effort", "low").put("exclude", true))

        val headers = mutableMapOf("Content-Type" to "application/json", "Accept" to "text/event-stream")
        if (p == Providers.FREE) headers["X-Vajra-Device"] = prefs.deviceId
        else headers["Authorization"] = "Bearer ${prefs.keyFor(p)}"
        if (p == Providers.OPENROUTER) { headers["HTTP-Referer"] = "https://github.com/harshadprabhu/vajra"; headers["X-Title"] = "Vajra" }

        val base = Providers.baseUrl(p, prefs).trimEnd('/')
        val filter = ThinkFilter(onText)
        sse("$base/chat/completions", headers, body, filter::add) { _, data ->
            JSONObject(data).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optString("content", "").orEmpty()
        }
        return filter.text()
    }

    // --- Claude: Messages API with the person's own key ---
    private fun claude(system: String, user: String, image: String?, maxTokens: Int, onText: (String) -> Unit): String {
        val content = JSONArray()
        if (image != null) content.put(JSONObject().put("type", "image").put("source",
            JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", image)))
        content.put(JSONObject().put("type", "text").put("text", user))
        val body = JSONObject()
            .put("model", prefs.modelFor(Providers.CLAUDE)).put("max_tokens", maxTokens).put("stream", true)
            .put("temperature", 0.2).put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val headers = mapOf(
            "Content-Type" to "application/json", "Accept" to "text/event-stream",
            "x-api-key" to prefs.keyFor(Providers.CLAUDE), "anthropic-version" to "2023-06-01",
        )
        return sse("https://api.anthropic.com/v1/messages", headers, body, onText) { event, data ->
            val o = JSONObject(data)
            when (o.optString("type", event)) {
                "content_block_delta" -> o.optJSONObject("delta")?.takeIf { it.optString("type") == "text_delta" }?.optString("text", "").orEmpty()
                "error" -> throw RuntimeException("Claude: " + (o.optJSONObject("error")?.optString("message") ?: data).take(200))
                else -> ""
            }
        }
    }

    // --- Sign in with ChatGPT: the Responses API with the person's ChatGPT plan ---
    private fun chatgpt(system: String, user: String, image: String?, onText: (String) -> Unit): String {
        val token = ChatGptSignIn.accessToken(prefs)
        val content = JSONArray().put(JSONObject().put("type", "input_text").put("text", user))
        if (image != null) content.put(JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64,$image"))
        val model = prefs.modelFor(Providers.CHATGPT).ifBlank { ChatGptSignIn.pickModel(prefs) }
        val body = JSONObject()
            .put("model", model).put("store", false).put("stream", true)
            .put("instructions", system)
            .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val headers = mapOf("Content-Type" to "application/json", "Accept" to "text/event-stream", "Authorization" to "Bearer $token")
        var completed = false
        val out = sse("https://api.openai.com/v1/responses", headers, body, onText) { event, data ->
            val o = JSONObject(data)
            when (o.optString("type", event)) {
                "response.output_text.delta" -> o.optString("delta", "")
                "response.completed" -> { completed = true; "" }
                "response.failed", "response.incomplete", "error" -> {
                    val err = o.optJSONObject("response")?.optJSONObject("error") ?: o.optJSONObject("error")
                    val code = err?.optString("code").orEmpty()
                    throw RuntimeException(when (code) {
                        "subscription_sharing_usage_limit_exceeded" -> "Your ChatGPT plan's limit for apps is used up for now."
                        "subscription_sharing_usage_unavailable" -> "Your ChatGPT plan can't be used by apps right now."
                        else -> "ChatGPT: " + (err?.optString("message") ?: data).take(200)
                    })
                }
                else -> ""
            }
        }
        if (!completed && out.isBlank()) throw RuntimeException("ChatGPT stopped before answering")
        return out
    }

    /**
     * Posts [body] and reads server-sent events. [piece] turns one event (name, data) into text.
     * Pieces go to [onText] as they arrive (unless onText is null: the caller filters them).
     */
    private fun sse(
        url: String, headers: Map<String, String>, body: JSONObject,
        onText: ((String) -> Unit)? = null, piece: (event: String, data: String) -> String,
    ): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        cancel?.conn = conn
        val full = StringBuilder()
        try {
            if (cancel?.cancelled == true) return ""
            conn.requestMethod = "POST"
            conn.connectTimeout = 20_000
            conn.readTimeout = 120_000 // our own server may wait for its GPU to start
            conn.doOutput = true
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val msg = try { JSONObject(err).let { o -> o.optJSONObject("error")?.optString("message") ?: o.optString("error") } } catch (_: Exception) { null }
                throw RuntimeException(friendlyError(url, code, msg?.takeIf { it.isNotBlank() } ?: err.take(200)))
            }
            var event = ""
            conn.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (cancel?.cancelled == true) break
                    if (line.startsWith("event:")) { event = line.removePrefix("event:").trim(); continue }
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val text = try { piece(event, data) } catch (e: RuntimeException) {
                        if (e is org.json.JSONException) "" else throw e
                    }
                    if (text.isNotEmpty()) { full.append(text); onText?.invoke(text) }
                }
            }
            return full.toString()
        } finally {
            conn.disconnect()
        }
    }

    private fun friendlyError(url: String, code: Int, msg: String): String = when {
        url.startsWith(Providers.freeUrl.ifEmpty { "-" }) && code == 429 -> msg.ifBlank { "Vajra Free is busy: wait a minute." }
        code == 401 || code == 403 -> "The AI at ${URL(url).host} refused the key or sign-in: $msg"
        code == 429 -> "Too many requests to the AI right now: $msg"
        else -> "AI error $code: $msg"
    }

    /**
     * Some Qwen models write a <think>…</think> block first. This hides it and passes the rest on
     * as it streams, so the first command still runs the moment its line is complete.
     */
    class ThinkFilter(private val onText: (String) -> Unit) {
        private val buf = StringBuilder()
        private var passing = false
        private val out = StringBuilder()
        fun add(piece: String) {
            if (passing) { out.append(piece); onText(piece); return }
            buf.append(piece)
            val head = buf.trimStart()
            when {
                head.isEmpty() -> return
                head.startsWith("<think>") -> {
                    val end = head.indexOf("</think>")
                    if (end < 0) return
                    passing = true
                    val rest = head.substring(end + 8).trimStart()
                    if (rest.isNotEmpty()) { out.append(rest); onText(rest) }
                }
                "<think>".startsWith(head.toString()) -> return // might still become <think>
                else -> { passing = true; val t = head.toString(); out.append(t); onText(t) }
            }
        }
        fun text() = out.toString()
    }
}
