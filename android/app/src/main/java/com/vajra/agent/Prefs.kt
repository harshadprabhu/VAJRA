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

    val isConfigured: Boolean
        get() = baseUrl.isNotEmpty() && apiKey.isNotEmpty()
}
