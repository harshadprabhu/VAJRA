package com.vajra.agent

import android.content.Context

/** Server settings, stored privately on the phone. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("vajra", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = sp.getString("base_url", "") ?: ""
        set(v) = sp.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = sp.edit().putString("api_key", v.trim()).apply()

    var model: String
        get() = sp.getString("model", "Qwen/Qwen3-8B") ?: "Qwen/Qwen3-8B"
        set(v) = sp.edit().putString("model", v.trim()).apply()

    /** "local_first" (default), "local_only" or "server_only". */
    var mode: String
        get() = sp.getString("mode", MODE_LOCAL_FIRST) ?: MODE_LOCAL_FIRST
        set(v) = sp.edit().putString("mode", v).apply()

    /** Show the floating Vajra bubble over other apps. */
    var bubble: Boolean
        get() = sp.getBoolean("bubble", true)
        set(v) = sp.edit().putBoolean("bubble", v).apply()

    /** Only act on speech that starts with "Vajra" (ignores other talk). */
    var wakeWord: Boolean
        get() = sp.getBoolean("wake_word", false)
        set(v) = sp.edit().putBoolean("wake_word", v).apply()

    /** Let the on-device model see a screenshot each step (never leaves the phone). */
    var vision: Boolean
        get() = sp.getBoolean("vision", true)
        set(v) = sp.edit().putBoolean("vision", v).apply()

    /** Speak answers and results out loud. */
    /** Voice replies are OFF by default (new key, so older installs also start silent). */
    var speak: Boolean
        get() = sp.getBoolean("voice_replies", false)
        set(v) = sp.edit().putBoolean("voice_replies", v).apply()

    /** Let the cloud AI see screenshots (off: only text about the screen is sent). */
    var cloudScreenshots: Boolean
        get() = sp.getBoolean("cloud_screenshots", false)
        set(v) = sp.edit().putBoolean("cloud_screenshots", v).apply()

    /** Ask before sending a message. Off: "send hi" / "message andy ..." just sends. */
    var confirmSend: Boolean
        get() = sp.getBoolean("confirm_send", false)
        set(v) = sp.edit().putBoolean("confirm_send", v).apply()

    val isConfigured: Boolean
        get() = baseUrl.isNotEmpty() && apiKey.isNotEmpty()

    companion object {
        const val MODE_LOCAL_FIRST = "local_first"
        const val MODE_LOCAL_ONLY = "local_only"
        const val MODE_SERVER_ONLY = "server_only"
    }
}
