package com.vajra.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Speech to text by AI, with the person's own key: Groq (Whisper large v3 turbo, about a third of a
 * second), Mistral (Voxtral) or Google Gemini (listens to the audio). The recording goes only to the
 * AI chosen here; nothing is kept.
 */
object Stt {
    /** Who can transcribe, fastest first. */
    fun providers(prefs: Prefs): List<String> =
        if (prefs.mode == Prefs.MODE_LOCAL_ONLY) emptyList()
        else listOf(Providers.GROQ, Providers.MISTRAL, Providers.GEMINI).filter { prefs.usable(it) }
            .sortedBy { if (it == prefs.roleFor("stt")) 0 else 1 } // the one you chose first

    fun budget(p: String) = Conductor.budget("stt:$p")

    fun transcribe(prefs: Prefs, p: String, wav: ByteArray, hint: String, cancel: LlmClient.Cancel? = null): String {
        budget(p).used(System.currentTimeMillis())
        return try {
            val raw = when (p) {
                Providers.GROQ -> whisper(prefs, p, "whisper-large-v3-turbo", wav, hint, cancel)
                Providers.MISTRAL -> whisper(prefs, p, "voxtral-mini-latest", wav, hint, cancel)
                else -> gemini(prefs, wav, hint, cancel)
            }
            budget(p).ok()
            EarsText.clean(raw, hint)
        } catch (e: LlmClient.AiError) {
            if (e.code == 429) budget(p).tooMany(System.currentTimeMillis())
            throw e
        }
    }

    /** OpenAI-style /audio/transcriptions (Groq, Mistral). */
    private fun whisper(prefs: Prefs, p: String, model: String, wav: ByteArray, hint: String, cancel: LlmClient.Cancel?): String {
        val b = "----vajra${System.nanoTime()}"
        val body = ByteArrayOutputStream()
        fun field(name: String, value: String) =
            body.write("--$b\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
        field("model", model)
        field("language", "en")
        field("temperature", "0")
        field("response_format", "json")
        if (p == Providers.GROQ) field("prompt", hint.take(800))
        body.write("--$b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
        body.write(wav)
        body.write("\r\n--$b--\r\n".toByteArray())
        val text = post("${Providers.baseUrl(p, prefs).trimEnd('/')}/audio/transcriptions", prefs.keyFor(p),
            "multipart/form-data; boundary=$b", body.toByteArray(), cancel)
        return JSONObject(text).optString("text")
    }

    /** Gemini listens to the audio through its OpenAI-compatible chat endpoint. */
    private fun gemini(prefs: Prefs, wav: ByteArray, hint: String, cancel: LlmClient.Cancel?): String {
        val audio = android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP)
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text",
                "Write down exactly what is said in this recording, word for word, in English letters. Output only the words. " +
                    "If nothing is said, output nothing. $hint"))
            .put(JSONObject().put("type", "input_audio").put("input_audio", JSONObject().put("data", audio).put("format", "wav")))
        val req = JSONObject().put("model", prefs.fastModelFor(Providers.GEMINI)).put("temperature", 0).put("max_tokens", 200)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val text = post("${Providers.baseUrl(Providers.GEMINI, prefs).trimEnd('/')}/chat/completions", prefs.keyFor(Providers.GEMINI),
            "application/json", req.toString().toByteArray(), cancel)
        return JSONObject(text).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
    }

    private fun post(url: String, key: String, type: String, body: ByteArray, cancel: LlmClient.Cancel?): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        cancel?.conn = conn
        try {
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.connectTimeout = 6_000; conn.readTimeout = 12_000
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.setRequestProperty("Content-Type", type)
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw LlmClient.AiError("Speech AI said $code: ${text.take(120)}", code, code == 429 || code >= 500)
            return text
        } finally { conn.disconnect() }
    }
}
