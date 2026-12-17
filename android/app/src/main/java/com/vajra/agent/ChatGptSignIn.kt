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
 * "Sign in with ChatGPT", OpenAI's flow for open-source apps (no client secret, no API key):
 * OpenID Connect + PKCE in the browser, callback to a tiny listener on 127.0.0.1 inside Vajra,
 * then the person's ChatGPT plan answers through the Responses API. Tokens stay on the phone.
 */
object ChatGptSignIn {
    private const val AUTH = "https://auth.openai.com/api/accounts/authorize"
    private const val TOKEN = "https://auth.openai.com/api/accounts/oauth/token"
    private const val RESOURCE = "https://api.openai.com/v1"
    private const val SCOPES = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
    private const val NEEDED_SCOPE = "chatgpt.tokens.use.direct"

    @Volatile private var listening: ServerSocket? = null

    /** Opens the browser to sign in. [done] gets null on success, else a short reason. Runs on a background thread. */
    fun start(context: Context, prefs: Prefs, done: (String?) -> Unit) {
        listening?.runCatching { close() }
        val server = (1455..1465).firstNotNullOfOrNull { port ->
            runCatching { ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")) }.getOrNull()
        } ?: return done("Couldn't open the sign-in listener on this phone")
        listening = server
        val redirect = "http://127.0.0.1:${server.localPort}/auth/callback"
        val verifier = random(48)
        val state = random(24)
        val nonce = random(24)
        val challenge = b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val params = linkedMapOf(
            "response_type" to "code",
            "client_id" to prefs.chatgptClientId.ifBlank { "dynamic_agent_client" },
            "redirect_uri" to redirect,
            "scope" to SCOPES,
            "resource" to RESOURCE,
            "state" to state,
            "nonce" to nonce,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
            "agent_name_hint" to "Vajra",
            "ext_agent_host_id" to prefs.chatgptHostId,
        )
        if (prefs.chatgptEmail.isNotBlank()) params["login_hint"] = prefs.chatgptEmail
        val url = AUTH + "?" + params.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }

        Thread {
            val result = try {
                server.soTimeout = 5 * 60_000
                server.accept().use { sock ->
                    val first = sock.getInputStream().bufferedReader().readLine().orEmpty() // GET /auth/callback?... HTTP/1.1
                    val query = first.split(" ").getOrNull(1)?.substringAfter('?', "").orEmpty()
                    val q = query.split('&').filter { '=' in it }.associate {
                        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                    }
                    val problem = when {
                        q["state"] != state -> "Sign-in didn't match; try again"
                        q["error"] != null -> "ChatGPT said: " + (q["error_description"] ?: q["error"])
                        q["code"].isNullOrBlank() -> "No sign-in code came back"
                        else -> null
                    }
                    val page = if (problem == null) "Signed in. You can go back to Vajra." else "Vajra: $problem"
                    sock.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n" +
                        "<html><body style='font-family:sans-serif;padding:40px;font-size:20px'>$page</body></html>").toByteArray())
                    if (problem != null) problem else {
                        q["client_id"]?.takeIf { it.isNotBlank() }?.let { prefs.chatgptClientId = it }
                        exchange(prefs, mapOf(
                            "grant_type" to "authorization_code",
                            "client_id" to prefs.chatgptClientId,
                            "code" to q.getValue("code"),
                            "code_verifier" to verifier,
                            "redirect_uri" to redirect,
                            "resource" to RESOURCE,
                        ))
                        null
                    }
                }
            } catch (e: java.net.SocketTimeoutException) {
                "Sign-in timed out"
            } catch (e: Exception) {
                e.message ?: "Sign-in failed"
            } finally {
                server.runCatching { close() }
                if (listening === server) listening = null
            }
            if (result == null) runCatching { prefs.setModelFor(Providers.CHATGPT, pickModel(prefs)) }
            // Bring Vajra back from the browser.
            context.startActivity(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            done(result)
        }.start()

        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** A current access token, refreshed when it is about to expire. */
    fun accessToken(prefs: Prefs): String {
        if (prefs.chatgptAccess.isNotBlank() && System.currentTimeMillis() < prefs.chatgptExpiresAt - 60_000) return prefs.chatgptAccess
        if (prefs.chatgptRefresh.isBlank()) throw RuntimeException("Sign in with ChatGPT again (Vajra settings)")
        synchronized(this) {
            if (prefs.chatgptAccess.isNotBlank() && System.currentTimeMillis() < prefs.chatgptExpiresAt - 60_000) return prefs.chatgptAccess
            exchange(prefs, mapOf(
                "grant_type" to "refresh_token",
                "client_id" to prefs.chatgptClientId,
                "refresh_token" to prefs.chatgptRefresh,
                "resource" to RESOURCE,
            ))
        }
        return prefs.chatgptAccess
    }

    /** A model from the account's own list, preferring a fast one. */
    fun pickModel(prefs: Prefs): String {
        val conn = URL("$RESOURCE/models").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000; conn.readTimeout = 20_000
            conn.setRequestProperty("Authorization", "Bearer ${accessToken(prefs)}")
            if (conn.responseCode !in 200..299) throw RuntimeException("Couldn't list ChatGPT models (${conn.responseCode})")
            val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val arr = o.optJSONArray("data") ?: o.optJSONArray("models") ?: throw RuntimeException("No ChatGPT models listed")
            val slugs = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .filter { !it.has("visibility") || it.optString("visibility") == "list" }
                .mapNotNull { (it.optString("slug").ifBlank { it.optString("id") }).ifBlank { null } }
            return slugs.firstOrNull { Regex("mini|fast|flash|instant", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                ?: slugs.firstOrNull() ?: throw RuntimeException("No ChatGPT models available to this account")
        } finally { conn.disconnect() }
    }

    private fun exchange(prefs: Prefs, form: Map<String, String>) {
        val conn = URL(TOKEN).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.connectTimeout = 15_000; conn.readTimeout = 20_000
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write(form.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }.toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                if (form["grant_type"] == "refresh_token" && code in 400..401) prefs.chatgptSignOut()
                throw RuntimeException("ChatGPT sign-in refused ($code). Sign in again in Vajra settings.")
            }
            val o = JSONObject(text)
            val scope = o.optString("scope")
            if (scope.isNotBlank() && NEEDED_SCOPE !in scope.split(' '))
                throw RuntimeException("ChatGPT didn't allow Vajra to use your plan (permission not granted)")
            // Replace token, expiry and the rotating refresh token together.
            prefs.chatgptAccess = o.getString("access_token")
            o.optString("refresh_token").takeIf { it.isNotBlank() }?.let { prefs.chatgptRefresh = it }
            prefs.chatgptExpiresAt = System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000
            o.optString("id_token").takeIf { it.isNotBlank() }?.let { emailFrom(it) }?.let { prefs.chatgptEmail = it }
        } finally { conn.disconnect() }
    }

    private fun emailFrom(idToken: String): String? = runCatching {
        val payload = idToken.split('.')[1]
        JSONObject(String(android.util.Base64.decode(payload, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)))
            .optString("email").ifBlank { null }
    }.getOrNull()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun random(n: Int) = b64url(ByteArray(n).also { SecureRandom().nextBytes(it) })
    private fun b64url(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
}
