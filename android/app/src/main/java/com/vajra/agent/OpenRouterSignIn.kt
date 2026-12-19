package com.vajra.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * "Sign in with OpenRouter": OpenRouter's official PKCE flow for apps. You approve Vajra in the browser,
 * OpenRouter hands back an API key that you control (and can revoke) on openrouter.ai, and one sign-in
 * gives Vajra hundreds of models. The key is stored only on this phone.
 */
object OpenRouterSignIn {
    @Volatile private var listening: ServerSocket? = null

    fun start(context: Context, prefs: Prefs, done: (String?) -> Unit) {
        listening?.runCatching { close() }
        val server = (3000..3010).firstNotNullOfOrNull { port ->
            runCatching { ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")) }.getOrNull()
        } ?: return done("Couldn't open the sign-in listener on this phone")
        listening = server
        val verifier = b64url(ByteArray(48).also { SecureRandom().nextBytes(it) })
        val challenge = b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val state = b64url(ByteArray(16).also { SecureRandom().nextBytes(it) })
        val callback = "http://127.0.0.1:${server.localPort}/callback"
        val url = "https://openrouter.ai/auth?callback_url=${enc(callback)}&code_challenge=${enc(challenge)}" +
            "&code_challenge_method=S256&state=${enc(state)}&key_label=${enc("Vajra")}"
        Thread {
            val result = try {
                server.soTimeout = 5 * 60_000
                server.accept().use { sock ->
                    val first = sock.getInputStream().bufferedReader().readLine().orEmpty()
                    val q = first.split(" ").getOrNull(1)?.substringAfter('?', "").orEmpty().split('&').filter { '=' in it }
                        .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                    val problem = when {
                        q["state"] != null && q["state"] != state -> "Sign-in didn't match; try again"
                        q["code"].isNullOrBlank() -> "No sign-in code came back"
                        else -> null
                    }
                    val page = if (problem == null) "Connected to OpenRouter. You can go back to Vajra." else "Vajra: $problem"
                    sock.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n" +
                        "<html><body style='font-family:sans-serif;padding:40px;font-size:20px'>$page</body></html>").toByteArray())
                    problem ?: exchange(prefs, q.getValue("code"), verifier)
                }
            } catch (e: java.net.SocketTimeoutException) { "Sign-in timed out" } catch (e: Exception) { e.message ?: "Sign-in failed" } finally {
                server.runCatching { close() }
                if (listening === server) listening = null
            }
            context.startActivity(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            done(result)
        }.start()
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Swaps the one-time code for the key. Returns null on success, else a short reason. */
    private fun exchange(prefs: Prefs, code: String, verifier: String): String? {
        val conn = URL("https://openrouter.ai/api/v1/auth/keys").openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.connectTimeout = 15_000; conn.readTimeout = 20_000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(JSONObject().put("code", code).put("code_verifier", verifier).put("code_challenge_method", "S256").toString().toByteArray()) }
            val ok = conn.responseCode in 200..299
            val text = (if (ok) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (!ok) return "OpenRouter refused the sign-in (${conn.responseCode})"
            val key = JSONObject(text).optString("key").ifBlank { return "OpenRouter didn't send a key" }
            prefs.setKeyFor(Providers.OPENROUTER, key)
            Conductor.openRouterModels(prefs)?.let { LogBus.log(it) }
            null
        } finally { conn.disconnect() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun b64url(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
}
