package com.vajra.agent

/**
 * Every AI Vajra can use. Connect as many as you like: the Conductor (Conductor.kt) gives each one
 * the job it is best at. The phone's own model still handles whatever it can first.
 *
 * Only official ways in: Sign in with ChatGPT and Sign in with OpenRouter (both allow apps like
 * Vajra), and API keys for the rest. Claude.ai and Gemini app subscriptions can't be used by other
 * apps (Anthropic's and Google's rules), so they are not offered as logins.
 */
object Providers {
    const val FREE = "free"
    const val CHATGPT = "chatgpt"
    const val CLAUDE = "claude"
    const val GEMINI = "gemini"
    const val OPENROUTER = "openrouter"
    const val OPENROUTER_STRONG = "thinkingmachines/inkling-2-mini"
    const val OPENROUTER_FAST = "google/gemini-2.5-flash"
    /** OpenRouter model ids Vajra once used that no longer work: treated as "not chosen". */
    val RETIRED = setOf("google/gemini-flash-latest", "qwen/qwen3-30b-a3b:free")
    /** Accounts that never bought credit: free models only (50 requests a day, 20 a minute, $0). */
    const val OPENROUTER_FREE_STRONG = "inclusionai/ling-3.0-flash-vl:free"
    const val OPENROUTER_FREE_FAST = "openrouter/free"
    val OPENROUTER_FREE_PREFERRED = listOf(OPENROUTER_FREE_STRONG, "meta-llama/llama-3.2-11b-vision-instruct:free", OPENROUTER_FREE_FAST)
    /** Good OpenRouter models to fall back on, in order, if the defaults disappear (all see pictures). */
    val OPENROUTER_PREFERRED = listOf(OPENROUTER_STRONG, "google/gemini-2.5-flash", "openai/gpt-5-mini", "qwen/qwen3-vl-30b-a3b-instruct", "google/gemini-2.5-flash-lite")
    const val PERPLEXITY = "perplexity"
    const val GROQ = "groq"
    const val DEEPSEEK = "deepseek"
    const val MISTRAL = "mistral"
    const val XAI = "xai"
    const val CEREBRAS = "cerebras"
    const val CUSTOM = "custom"

    /** How a provider is shown and reached. */
    data class Info(
        val name: String,
        val detail: String,
        val base: String = "",
        val keyUrl: String? = null,
        val keyPattern: Regex? = null,
        val help: String = "",
        val strong: String = "",    // default model for hard work (seeing screens, planning)
        val fast: String = "",      // default model for quick jobs (answers, yes/no checks)
        val vision: Boolean = false, // can look at screenshots
        val quality: Int = 50,      // starting guess at accuracy (the scoreboard learns the real one)
        val icon: String = "•",
    ) {
        /** Typical time to the first line of a reply before Vajra has measured it (ms). */
        val priorMs: Int get() = PRIOR_MS[name] ?: 1800
    }

    private val PRIOR_MS = mapOf(
        "Groq" to 450, "Cerebras" to 450, "Google Gemini" to 1000, "Mistral" to 1200, "ChatGPT" to 1400,
        "Claude" to 1500, "xAI Grok" to 1500, "Vajra Free" to 1500, "Perplexity" to 1800, "OpenRouter" to 2000, "DeepSeek" to 2500,
    )

    private val INFO = linkedMapOf(
        FREE to Info("Vajra Free", "Qwen, no sign-in", quality = 40, icon = "V"),
        CHATGPT to Info("ChatGPT", "sign in with your ChatGPT plan", vision = true, quality = 90, icon = "O"),
        CLAUDE to Info("Claude", "your Anthropic API key", "https://api.anthropic.com/v1",
            "https://console.anthropic.com/settings/keys", Regex("sk-ant-[0-9A-Za-z_-]{20,}"),
            "Paid per use (a Claude Pro plan can't be used by other apps). Create a key, copy it, come back: Vajra fills it in.",
            "claude-sonnet-5-5", "claude-haiku-5-5", vision = true, quality = 92, icon = "A"),
        GEMINI to Info("Google Gemini", "your free API key", "https://generativelanguage.googleapis.com/v1beta/openai",
            "https://aistudio.google.com/apikey", Regex("AIza[0-9A-Za-z_-]{30,}"),
            "Free. Tap \"Create API key\", copy it and come back: Vajra fills it in. On the free plan Google may use what's sent to improve its products.",
            "gemini-flash-latest", "gemini-flash-lite-latest", vision = true, quality = 85, icon = "G"),
        OPENROUTER to Info("OpenRouter", "sign in: hundreds of models", "https://openrouter.ai/api/v1",
            "https://openrouter.ai/keys", Regex("sk-or-[0-9A-Za-z_-]{20,}"),
            "Sign in to connect hundreds of models (Qwen, DeepSeek, Llama, Grok, Mistral...). Models ending in :free cost nothing, with limits.",
            // Dec 19 2026: the old ids (google/gemini-flash-latest: not on OpenRouter; qwen/qwen3-30b-a3b:free: no servers)
            // made every OpenRouter request fail. Inkling 2 Mini (Thinking Machines, open, sees pictures, ~$0.03-0.08 per
            // million input tokens) acts; Gemini 2.5 Flash is the backup. Conductor.autoPickModels repairs stale ids.
            OPENROUTER_STRONG, OPENROUTER_FAST, vision = true, quality = 80, icon = "R"),
        PERPLEXITY to Info("Perplexity", "your API key: live web answers", "https://api.perplexity.ai",
            "https://www.perplexity.ai/settings/api", Regex("pplx-[0-9A-Za-z]{20,}"),
            "Best for questions about now (news, prices, scores): answers come with sources from the web. Paid per use.",
            "sonar-pro", "sonar", quality = 75, icon = "P"),
        GROQ to Info("Groq", "your free key: very fast", "https://api.groq.com/openai/v1",
            "https://console.groq.com/keys", Regex("gsk_[0-9A-Za-z]{20,}"),
            "Free key, no card. The fastest replies: great for quick answers and checks.",
            "qwen/qwen3-32b", "qwen/qwen3-32b", quality = 65, icon = "Q"),
        DEEPSEEK to Info("DeepSeek", "your API key", "https://api.deepseek.com",
            "https://platform.deepseek.com/api_keys", null, "Low cost, strong at reasoning. Text only.",
            "deepseek-chat", "deepseek-chat", quality = 75, icon = "D"),
        MISTRAL to Info("Mistral", "your API key", "https://api.mistral.ai/v1",
            "https://console.mistral.ai/api-keys", null, "European models; has a free plan.",
            "mistral-medium-latest", "mistral-small-latest", vision = true, quality = 70, icon = "M"),
        XAI to Info("xAI Grok", "your API key", "https://api.x.ai/v1",
            "https://console.x.ai", Regex("xai-[0-9A-Za-z]{20,}"), "Grok models. Paid per use.",
            "", "", vision = true, quality = 80, icon = "X"),
        CEREBRAS to Info("Cerebras", "your free key: very fast", "https://api.cerebras.ai/v1",
            "https://cloud.cerebras.ai", Regex("csk-[0-9A-Za-z]{20,}"), "Free key. Extremely fast open models for quick jobs.",
            "", "", quality = 60, icon = "C"),
        CUSTOM to Info("Other server", "OpenAI-compatible", quality = 50, icon = "⋯"),
    )

    val ALL: List<String> = INFO.keys.toList()

    fun info(p: String) = INFO[p] ?: INFO.getValue(CUSTOM)

    /** The Vajra Free proxy (server/free-proxy), set at build time. Empty: not set up yet. */
    val freeUrl: String get() = BuildConfig.FREE_URL.trim().trimEnd('/')

    fun label(p: String) = info(p).let { "${it.name} (${it.detail})" }
    fun keyHelp(p: String) = info(p).help
    fun keyUrl(p: String) = info(p).keyUrl
    fun keyPattern(p: String) = info(p).keyPattern
    fun vision(p: String) = info(p).vision

    fun defaultModel(p: String) = when (p) {
        FREE -> "vajra-free"
        CHATGPT -> "" // picked from the account's own list after sign-in
        CUSTOM -> "Qwen/Qwen3-8B"
        else -> info(p).strong
    }

    fun defaultFastModel(p: String) = info(p).fast

    /** Base URL for the OpenAI-style providers. */
    fun baseUrl(p: String, prefs: Prefs) = when (p) {
        FREE -> "$freeUrl/v1"
        CUSTOM -> prefs.baseUrl
        else -> info(p).base
    }
}
