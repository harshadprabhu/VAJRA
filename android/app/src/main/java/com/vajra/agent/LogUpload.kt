package com.vajra.agent

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Private log upload (off by default; Harshad, Dec 19 2026). Every 10 minutes, and when you say "send my log", the new
 * part of Vajra's log is cleaned (LogText.clean) and saved as one file in YOUR private GitHub repository, with a token you
 * made for that one repository. Nothing goes anywhere else, and never to Vajra's public repository.
 */
object LogUpload {
    @Volatile private var sentUpTo = 0L
    @Volatile private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        Thread {
            while (true) {
                try { Thread.sleep(10 * 60_000L) } catch (_: InterruptedException) { return@Thread }
                try { upload(ctx.applicationContext) } catch (_: Exception) {}
            }
        }.apply { isDaemon = true; name = "log-upload" }.start()
    }

    private fun isPrivate(repo: String, token: String): Boolean {
        val c = URL("https://api.github.com/repos/$repo").openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 15000
        c.setRequestProperty("Authorization", "Bearer $token"); c.setRequestProperty("Accept", "application/vnd.github+json")
        return try { c.responseCode == 200 && JSONObject(c.inputStream.bufferedReader().readText()).optBoolean("private", false) }
            catch (_: Exception) { false } finally { c.disconnect() }
    }

    /** Uploads what's new. Returns a short sentence for the user. */
    fun upload(ctx: Context): String {
        val prefs = Prefs(ctx)
        if (!prefs.logUpload) return "Log upload is off. Switch it on in Vajra's settings."
        val repo = LogText.repo(prefs.logRepo) ?: return "Add your private repository for logs in Vajra's settings."
        if (prefs.logToken.isBlank()) return "Add the token for your log repository in Vajra's settings."
        if (repo.equals("harshadprabhu/vajra", true)) return "Logs never go to Vajra's public repository. Choose a private one."
        // Only to a PRIVATE repository: a public one would show the log to everyone.
        if (!isPrivate(repo, prefs.logToken)) return "Your log repository must be private, and the token must be able to see it."
        val since = sentUpTo
        val now = System.currentTimeMillis()
        val text = LogText.cleanAll(LogBus.timedSince(since))
        if (text.isBlank()) return "Nothing new in the log."
        val name = java.text.SimpleDateFormat("yyyy-MM-dd/HHmmss", java.util.Locale.US).format(java.util.Date(now))
        val path = "logs/$name-${android.os.Build.MODEL.replace(Regex("[^A-Za-z0-9]"), "")}.txt"
        val body = JSONObject().put("message", "Vajra log $name")
            .put("content", Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)).toString()
        val c = URL("https://api.github.com/repos/$repo/contents/$path").openConnection() as HttpURLConnection
        c.requestMethod = "PUT"; c.connectTimeout = 15000; c.readTimeout = 30000; c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer ${prefs.logToken}")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        c.disconnect()
        return if (code in 200..299) { sentUpTo = now; "Log sent to your repository." }
            else if (code == 401 || code == 403 || code == 404) "Your log repository refused the upload ($code). Check the token can write to it."
            else "The log upload failed ($code). I'll try again in 10 minutes."
    }
}
