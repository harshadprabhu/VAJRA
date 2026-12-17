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
        CLAUDE -> "Get a key at console.anthropic.com → API keys (paid per use)."
        GEMINI -> "Get a free key at aistudio.google.com/apikey. On the free plan Google may use what's sent to improve its products."
        OPENROUTER -> "Get a key at openrouter.ai/keys. Models ending in :free cost nothing (with limits)."
        else -> ""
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
