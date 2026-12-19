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
        // Not chosen yet: with a cloud AI connected the AI does the thinking (the phone model was slower and weaker);
        // phone first only when there's no cloud AI. A choice you made stays.
        get() = sp.getString("mode", null) ?: if (isConfigured) MODE_SERVER_ONLY else MODE_LOCAL_FIRST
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
        get() = sp.getBoolean("cloud_screenshots_v2", true) // on by default (Harshad: fastest result), Dec 2026
        set(v) = sp.edit().putBoolean("cloud_screenshots_v2", v).apply()

    /** Ask before sending a message. Off: "send hi" / "message andy ..." just sends. */
    /** Private log upload to the user's own GitHub repository (off by default). */
    var logUpload: Boolean
        get() = sp.getBoolean("log_upload", false)
        set(v) = sp.edit().putBoolean("log_upload", v).apply()
    var logRepo: String
        get() = sp.getString("log_repo", "") ?: ""
        set(v) = sp.edit().putString("log_repo", v.trim()).apply()
    var logToken: String
        get() = sp.getString("log_token", "") ?: ""
        set(v) = sp.edit().putString("log_token", v.trim()).apply()

    var confirmSend: Boolean
        get() = sp.getBoolean("confirm_send", false)
        set(v) = sp.edit().putBoolean("confirm_send", v).apply()

    /** Which cloud AI Vajra uses: see [Providers]. New installs start on the free tier. */
    var provider: String
        get() = sp.getString("provider", null) ?: if (baseUrl.isNotEmpty()) Providers.CUSTOM else Providers.FREE
        set(v) = sp.edit().putString("provider", v).apply()

    /** The user's own key for a provider (Claude, Gemini, OpenRouter). Stays on the phone. */
    fun keyFor(p: String): String = if (p == Providers.CUSTOM) apiKey else sp.getString("key_$p", "") ?: ""
    fun setKeyFor(p: String, v: String) {
        if (p == Providers.CUSTOM) apiKey = v else sp.edit().putString("key_$p", v.trim()).apply()
    }

    /** The model picked for a provider, or the provider's default. */
    fun modelFor(p: String): String = if (p == Providers.CUSTOM) model else
        sp.getString("model_$p", null)?.takeIf { it.isNotBlank() && it !in Providers.RETIRED } ?: Providers.defaultModel(p)
    fun setModelFor(p: String, v: String) {
        if (p == Providers.CUSTOM) model = v else sp.edit().putString("model_$p", v.trim()).apply()
    }

    /** The quick model for a provider (answers, yes/no checks), or the provider's default. Blank: same as [modelFor]. */
    /** Until when an AI's free allowance for today is used up (0 = not). Kept across restarts. */
    fun outUntil(p: String): Long = sp.getLong("out_until_$p", 0L)
    fun setOutUntil(p: String, t: Long) = sp.edit().putLong("out_until_$p", t).apply()

    fun fastModelFor(p: String): String = sp.getString("fastmodel_$p", null)?.takeIf { it.isNotBlank() && it !in Providers.RETIRED }
        ?: Providers.defaultFastModel(p).ifBlank { modelFor(p) }
    fun setFastModelFor(p: String, v: String) = sp.edit().putString("fastmodel_$p", v.trim()).apply()

    /** The Conductor's scoreboard: how each AI has done, overall and per app. */
    var scoreboard: String
        get() = sp.getString("conductor_scores", "") ?: ""
        set(v) = sp.edit().putString("conductor_scores", v).apply()

    /** OpenRouter sign-in in progress (PKCE verifier), kept in case Android closes Vajra meanwhile. */
    var pendingVerifier: String
        get() = sp.getString("pending_verifier", "") ?: ""
        set(v) = sp.edit().putString("pending_verifier", v).apply()

    /** A random id for this install, so the free tier can share its limits fairly. Not tied to the person. */
    val deviceId: String
        get() = sp.getString("device_id", null) ?: java.util.UUID.randomUUID().toString().also {
            sp.edit().putString("device_id", it).apply()
        }

    // Sign in with ChatGPT (tokens stay on the phone).
    var chatgptClientId: String
        get() = sp.getString("cg_client_id", "") ?: ""
        set(v) = sp.edit().putString("cg_client_id", v).apply()
    val chatgptHostId: String
        get() = sp.getString("cg_host_id", null) ?: ("urn:uuid:" + java.util.UUID.randomUUID()).also {
            sp.edit().putString("cg_host_id", it).apply()
        }
    var chatgptAccess: String
        get() = sp.getString("cg_access", "") ?: ""
        set(v) = sp.edit().putString("cg_access", v).apply()
    var chatgptRefresh: String
        get() = sp.getString("cg_refresh", "") ?: ""
        set(v) = sp.edit().putString("cg_refresh", v).apply()
    var chatgptExpiresAt: Long
        get() = sp.getLong("cg_expires", 0L)
        set(v) = sp.edit().putLong("cg_expires", v).apply()
    var chatgptEmail: String
        get() = sp.getString("cg_email", "") ?: ""
        set(v) = sp.edit().putString("cg_email", v).apply()
    fun chatgptSignOut() = sp.edit().remove("cg_access").remove("cg_refresh").remove("cg_expires").remove("cg_email").apply()

    /** True when the chosen cloud AI is ready to use. */
    val isConfigured: Boolean get() = readyFor(provider)

    /** True when this cloud AI has what it needs (key, sign-in or free server). */
    fun readyFor(p: String): Boolean = when (p) {
            Providers.FREE -> Providers.freeUrl.isNotEmpty()
            Providers.CHATGPT -> chatgptRefresh.isNotEmpty() || chatgptAccess.isNotEmpty()
            Providers.CUSTOM -> baseUrl.isNotEmpty() && apiKey.isNotEmpty()
            else -> keyFor(p).isNotEmpty()
        }

    /** Swarm mode: several AIs work on the same job at once (see Swarm.kt). */
    /** The Accessibility disclosure version the person agreed to (0 = not yet; -1 = said no). */
    var accessConsent: Int
        get() = sp.getInt("access_consent", 0)
        set(v) = sp.edit().putInt("access_consent", v).apply()
    val agreed: Boolean get() = accessConsent >= Disclosure.VERSION

    /** Hands-free: start listening by itself whenever Vajra starts (no tap needed). On by default. */
    /** Say your PIN aloud when a payment asks for it: heard on this phone only, typed, never stored (Harshad, Dec 19 2026). */
    var voicePin: Boolean
        get() = sp.getBoolean("voice_pin", true)
        set(v) = sp.edit().putBoolean("voice_pin", v).apply()

    /** After every request that changes something, a second AI checks the screen before "done" is said. */
    var verifyOnScreen: Boolean
        get() = sp.getBoolean("verify_on_screen", true)
        set(v) = sp.edit().putBoolean("verify_on_screen", v).apply()

    /** Understand first: your AI reads every request (except short reflexes) with the screen before anything is done. */
    var understandFirst: Boolean
        get() = sp.getBoolean("understand_first", true)
        set(v) = sp.edit().putBoolean("understand_first", v).apply()

    /** Acting while you talk: each finished, safe part of a long request runs before you finish the sentence. */
    var actWhileTalking: Boolean
        get() = sp.getBoolean("act_while_talking", true)
        set(v) = sp.edit().putBoolean("act_while_talking", v).apply()

    var handsFree: Boolean
        get() = sp.getBoolean("hands_free", true)
        set(v) = sp.edit().putBoolean("hands_free", v).apply()

    /** AI ears: an AI with the person's key (Groq/Mistral/Gemini) writes down what was said, instead of the phone's recogniser. */
    var aiEars: Boolean
        get() = sp.getBoolean("ai_ears", true)
        set(v) = sp.edit().putBoolean("ai_ears", v).apply()

    /** Vajra Live: one live Gemini session hears, sees, speaks and acts (Skydive's design). Needs a Gemini key. */
    var liveMode: Boolean
        get() = sp.getBoolean("live_mode", true)
        set(v) = sp.edit().putBoolean("live_mode", v).apply()

    /** The text-to-speech voice Vajra speaks with (blank: the phone's default). */
    var voiceName: String
        get() = sp.getString("voice_name", "") ?: ""
        set(v) = sp.edit().putString("voice_name", v).apply()

    /** Team mode (the Conductor): all connected AIs share the work. On by default (Harshad, Dec 2026). */
    var swarm: Boolean
        get() = sp.getBoolean("team_mode_v2", false) // off: one AI (Harshad, Dec 17 2026: many AIs made it lag)
        set(v) = sp.edit().putBoolean("team_mode_v2", v).apply()

    /** Set up AND switched on (the on/off chips in "Your AIs"). A switched-off AI is never used for anything. */
    fun usable(p: String): Boolean = readyFor(p) && p in swarmMembers

    /**
     * Which AI does which job: "auto" (Vajra picks by measured speed and accuracy), a provider id, or "off".
     * Jobs: act (works the screen), quick (quick answers and planning), web (live web answers),
     * stt (writes down your speech for AI ears).
     */
    fun roleFor(job: String): String = sp.getString("role_$job", "auto") ?: "auto"
    fun setRole(job: String, v: String) = sp.edit().putString("role_$job", v).apply()

    /** Which AIs are switched on: provider ids plus Swarm.PHONE for the on-device model. */
    var swarmMembers: Set<String>
        get() = sp.getString("swarm_members", null)?.split(',')?.filter { it.isNotBlank() }?.toSet()
            ?: Providers.ALL.toSet()
        set(v) = sp.edit().putString("swarm_members", v.joinToString(",")).apply()

    /** The free tier is text-only; every other choice can look at screenshots (if the user allows it). */
    val cloudCanSee: Boolean
        get() = cloudScreenshots && provider != Providers.FREE

    companion object {
        const val MODE_LOCAL_FIRST = "local_first"
        const val MODE_LOCAL_ONLY = "local_only"
        const val MODE_SERVER_ONLY = "server_only"
    }
}
