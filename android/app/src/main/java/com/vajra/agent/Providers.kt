package com.vajra.agent

/**
 * The cloud AIs Vajra can use. The person picks one; the phone's own model still handles
 * whatever it can first (unless "Server only" is chosen).
 *
 * Only official ways in: Sign in with ChatGPT (OpenAI allows open-source apps to use it),
 * and API keys for Claude, Gemini and OpenRouter. Claude.ai and Gemini app logins can't be
 * used by other apps (Anthropic's and Google's rules), so they are not offered.
 */
object Providers {
    const val FREE = "free"
    const val CHATGPT = "chatgpt"
    const val CLAUDE = "claude"
    const val GEMINI = "gemini"
    const val OPENROUTER = "openrouter"
    const val CUSTOM = "custom"

    val ALL = listOf(FREE, CHATGPT, CLAUDE, GEMINI, OPENROUTER, CUSTOM)

    /** The Vajra Free proxy (server/free-proxy), set at build time. Empty: not set up yet. */
    val freeUrl: String get() = BuildConfig.FREE_URL.trim().trimEnd('/')

    fun label(p: String) = when (p) {
        FREE -> "Vajra Free (Qwen, no sign-in)"
        CHATGPT -> "Sign in with ChatGPT (uses your ChatGPT plan)"
        CLAUDE -> "Claude (your Anthropic API key)"
        GEMINI -> "Google Gemini (your free API key)"
        OPENROUTER -> "OpenRouter (your key, many models)"
        else -> "Other server (OpenAI-compatible)"
    }

    fun keyHelp(p: String) = when (p) {
        CLAUDE -> "Paid per use. Tap below, create a key, copy it, come back: Vajra fills it in."
        GEMINI -> "Free. Tap below, tap \"Create API key\", copy it and come back: Vajra fills it in. On the free plan Google may use what's sent to improve its products."
        OPENROUTER -> "Tap below, create a key, copy it, come back: Vajra fills it in. Models ending in :free cost nothing (with limits)."
        else -> ""
    }

    /** Where to get a key (opened in the browser, where the person is already signed in). */
    fun keyUrl(p: String) = when (p) {
        GEMINI -> "https://aistudio.google.com/apikey"
        CLAUDE -> "https://console.anthropic.com/settings/keys"
        OPENROUTER -> "https://openrouter.ai/keys"
        else -> null
    }

    /** What a copied key looks like, so Vajra can pick it up from the clipboard. */
    fun keyPattern(p: String): Regex? = when (p) {
        GEMINI -> Regex("AIza[0-9A-Za-z_-]{30,}")
        CLAUDE -> Regex("sk-ant-[0-9A-Za-z_-]{20,}")
        OPENROUTER -> Regex("sk-or-[0-9A-Za-z_-]{20,}")
        else -> null
    }

    fun defaultModel(p: String) = when (p) {
        FREE -> "vajra-free"
        CHATGPT -> "" // picked from the account's own list after sign-in
        CLAUDE -> "claude-haiku-5-5"
        GEMINI -> "gemini-flash-latest"
        OPENROUTER -> "qwen/qwen3-30b-a3b:free"
        else -> "Qwen/Qwen3-8B"
    }

    /** Base URL for the OpenAI-style providers. */
    fun baseUrl(p: String, prefs: Prefs) = when (p) {
        FREE -> "$freeUrl/v1"
        GEMINI -> "https://generativelanguage.googleapis.com/v1beta/openai"
        OPENROUTER -> "https://openrouter.ai/api/v1"
        else -> prefs.baseUrl
    }
}
