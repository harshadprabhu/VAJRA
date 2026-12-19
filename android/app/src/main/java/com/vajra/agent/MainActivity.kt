package com.vajra.agent

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Vajra's home and settings. Commands live on the floating bubble; this screen shows whether Vajra is
 * ready (and walks you through what isn't), what it did recently, and lets you pick its AI.
 */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var agent: Agent
    private lateinit var ui: Ui
    private lateinit var scroller: ScrollView
    private lateinit var orb: Orb
    private lateinit var heroTitle: TextView
    private lateinit var heroSub: TextView
    private lateinit var heroBody: LinearLayout
    private lateinit var statusPill: FrameLayout
    private lateinit var recentList: LinearLayout
    private lateinit var aiCard: LinearLayout
    private lateinit var aiRows: LinearLayout
    private lateinit var aiDetails: LinearLayout
    private lateinit var swarmChips: FlowLayout
    private lateinit var swarmCount: TextView
    private lateinit var jobRows: LinearLayout

    private fun name(p: String) = Providers.info(p).name

    /** The jobs, what each can be set to, and how to show the current choice. */
    private fun jobChoices(job: String): List<Pair<String, String>> {
        val on = Providers.ALL.filter { prefs.usable(it) }
        return when (job) {
            // All three are always offered (Dec 20 2026: with the keys gone, Live and AI ears vanished from this list and
            // hearing sat on the beeping phone recogniser); one that needs a key says so and opens its key form.
            "hearing" -> listOf(
                "live" to "Vajra Live (Gemini's voice)" + if (prefs.usable(Providers.GEMINI)) "" else " · add a Gemini key",
                "ears" to "AI ears (an AI writes down your words)" + if (Stt.providers(prefs).isNotEmpty()) "" else " · add a Groq key",
                "phone" to "The phone's own recogniser (plays a tone)")
            "stt" -> listOf("auto" to "Automatic (fastest first)") +
                listOf(Providers.GROQ, Providers.MISTRAL, Providers.GEMINI).filter { prefs.usable(it) }.map { it to name(it) }
            "web" -> listOf("auto" to "Automatic (Perplexity if on)", "off" to "Off") + on.map { it to name(it) }
            else -> listOf("auto" to "Automatic (fastest accurate, measured)") + on.map { it to name(it) }
        }
    }

    private fun jobValue(job: String): String = when (job) {
        "hearing" -> when { prefs.liveMode && prefs.usable(Providers.GEMINI) -> "live"; prefs.aiEars && Stt.providers(prefs).isNotEmpty() -> "ears"; else -> "phone" }
        else -> prefs.roleFor(job)
    }

    /** What the hearing row shows: the choice in use, and why, when Live or AI ears was chosen but has no key. */
    private fun hearingLabel(): String {
        val cur = jobValue("hearing")
        return when {
            cur != "phone" -> jobChoices("hearing").first { it.first == cur }.second
            prefs.liveMode || prefs.aiEars -> "The phone's own recogniser (no Gemini or Groq key on this phone yet)"
            else -> "The phone's own recogniser (plays a tone)"
        }
    }

    /** A key was saved: that AI is switched on, and hearing moves off the phone recogniser if it can. */
    private fun keyAdded(p: String) {
        if (!prefs.readyFor(p)) return
        prefs.swarmMembers = prefs.swarmMembers + p
        if (p == Providers.GEMINI && !prefs.liveMode && !prefs.aiEars) { prefs.liveMode = true; prefs.aiEars = true }
        if (p == Providers.GEMINI || p == Providers.GROQ || p == Providers.MISTRAL) {
            if (!prefs.aiEars && !prefs.liveMode) prefs.aiEars = true
            VajraService.instance?.let { s -> s.overlayOrNull()?.let { o -> if (o.listening) { o.setListening(false); o.setListening(true) } } }
        }
    }

    /** Open the key form of [p] in "Your AI" and scroll to it. */
    private fun openKeyForm(p: String) {
        if (!::aiDetails.isInitialized) return
        showDetails(p)
        scroller.post { scroller.smoothScrollTo(0, aiCard.top) }
        toast("Add your ${Providers.label(p).substringBefore(" (")} key here")
    }

    private fun setJob(job: String, v: String) {
        if (job == "hearing") {
            prefs.liveMode = v == "live"; prefs.aiEars = v != "phone"
            when {
                v == "live" && !prefs.usable(Providers.GEMINI) -> openKeyForm(Providers.GEMINI)
                v == "ears" && Stt.providers(prefs).isEmpty() -> openKeyForm(Providers.GROQ)
                else -> {
                    // Switch now (it used to wait for a mute and unmute of the bubble).
                    VajraService.instance?.overlayOrNull()?.let { o -> if (o.listening) { o.setListening(false); o.setListening(true) } }
                    toast("Hearing switched")
                }
            }
        }
        else prefs.setRole(job, v)
        refreshSwarm(); refreshHero()
    }

    private val JOBS = listOf(
        "hearing" to "Hearing you and talking back",
        "act" to "Doing tasks on the screen",
        "quick" to "Quick answers and planning",
        "web" to "Live web answers (news, prices)",
        "stt" to "Writing down your words (AI ears)",
    )

    private fun refreshJobs() {
        if (!::jobRows.isInitialized) return
        jobRows.removeAllViews()
        for ((job, title) in JOBS) {
            val choices = jobChoices(job)
            val cur = jobValue(job)
            val label = if (job == "hearing") hearingLabel()
                else choices.firstOrNull { it.first == cur }?.second ?: (if (cur == "auto") "Automatic" else "${name(cur)} (switched off)")
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(0, ui.px(10), 0, ui.px(10)); isClickable = true
                addView(ui.text(title, 14.5f, Ui.TEXT, ui.medium))
                addView(ui.text("$label  ›", 13.5f, Ui.BLUE))
                setOnClickListener {
                    val idx = choices.indexOfFirst { it.first == cur }
                    android.app.AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(title)
                        .setSingleChoiceItems(choices.map { it.second }.toTypedArray(), idx) { d, which -> setJob(job, choices[which].first); d.dismiss() }
                        .setNegativeButton("Cancel", null).show()
                }
            }
            if (jobRows.childCount > 0) jobRows.addView(ui.divider())
            jobRows.addView(row)
        }
    }

    /** What we recommend: ChatGPT does the screen work, the fastest AI answers, Gemini Live listens, Groq writes. */
    private fun recommendedJobs() {
        val u = { p: String -> prefs.usable(p) }
        prefs.setRole("act", listOf(Providers.CHATGPT, Providers.CLAUDE, Providers.GEMINI).firstOrNull(u) ?: "auto")
        prefs.setRole("quick", listOf(Providers.GROQ, Providers.CEREBRAS, Providers.GEMINI).firstOrNull(u) ?: "auto")
        prefs.setRole("web", if (u(Providers.PERPLEXITY)) Providers.PERPLEXITY else "auto")
        prefs.setRole("stt", listOf(Providers.GROQ, Providers.MISTRAL, Providers.GEMINI).firstOrNull(u) ?: "auto")
        prefs.liveMode = u(Providers.GEMINI); prefs.aiEars = Stt.providers(prefs).isNotEmpty()
        refreshSwarm(); refreshHero()
        toast("Recommended setup chosen")
    }
    private lateinit var modelRow: FrameLayout
    private lateinit var logView: TextView
    private var waitingForKey: String? = null
    private val logLines = ArrayDeque<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        agent = Agent.get(this)
        setContentView(buildUi())
        LogBus.all().takeLast(200).forEach { logLines.addLast(it) }
        logView.text = logLines.joinToString("\n")
        LogBus.listen(logListener)
        val needed = mutableListOf(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE, Manifest.permission.READ_CALENDAR,
        )
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
            needed.add(Manifest.permission.READ_MEDIA_IMAGES)
        } else needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), MIC_REQUEST)
    }

    private val logListener: (String) -> Unit = { line -> addLog(line) }

    override fun onDestroy() {
        LogBus.unlisten(logListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
        // Shown during normal use until answered (and again after its text changes), not hidden in a menu.
        if (prefs.accessConsent == 0 || (prefs.accessConsent in 1 until Disclosure.VERSION)) showDisclosure()
    }

    private var disclosure: android.app.Dialog? = null

    /**
     * The Accessibility disclosure: what Vajra reads, how it's used and shared, and the person's control.
     * Its own screen (not mixed with other permissions); nothing happens until they tick the box and agree.
     */
    private fun showDisclosure() {
        if (disclosure?.isShowing == true) return
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.px(22), ui.px(28), ui.px(22), ui.px(24)) }
        body.addView(ui.text(Disclosure.TITLE, 24f, Ui.TEXT, ui.medium))
        body.addView(ui.space(14))
        for ((head, text) in Disclosure.SECTIONS) {
            body.addView(ui.text(head, 15.5f, Ui.TEXT, ui.medium))
            body.addView(ui.space(4))
            body.addView(ui.text(text, 14f, Ui.SUB).apply { setLineSpacing(0f, 1.25f) })
            body.addView(ui.space(14))
        }
        val agree = android.widget.CheckBox(this).apply {
            text = Disclosure.AGREE_BOX; setTextColor(Ui.TEXT); textSize = 14.5f
            buttonTintList = android.content.res.ColorStateList.valueOf(Ui.BLUE)
        }
        body.addView(agree)
        body.addView(ui.space(12))
        val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val accept = ui.primary(Disclosure.AGREE_BUTTON) {
            if (!agree.isChecked) { toast("Tick the box first if you agree"); return@primary }
            prefs.accessConsent = Disclosure.VERSION
            addLog("You agreed to the Accessibility disclosure (version ${Disclosure.VERSION}).")
            dialog.dismiss()
            if (!hands()) startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            refreshAll()
        }.apply { alpha = 0.45f }
        agree.setOnCheckedChangeListener { _, on -> accept.alpha = if (on) 1f else 0.45f }
        body.addView(accept)
        body.addView(ui.space(8))
        body.addView(ui.glassButton(Disclosure.DECLINE_BUTTON) {
            prefs.accessConsent = -1
            dialog.dismiss()
            toast(Disclosure.DECLINED_NOTE)
            refreshAll()
        })
        body.addView(ui.space(14))
        body.addView(ui.sub("Can't tap? Vajra reads this aloud; then say \"I agree\" or \"no thanks\". To turn Vajra on in Android's " +
            "settings without hands, use Google's free Voice Access app (say \"tap Vajra\", \"tap Use Vajra\"), or ask someone to help once."))
        dialog.setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(10, 14, 19)); addView(body) })
        dialog.setCancelable(false)
        disclosure = dialog
        dialog.show()
        readAloudAndListen(dialog) { yes ->
            if (yes) { agree.isChecked = true; accept.performClick() }
            else { prefs.accessConsent = -1; dialog.dismiss(); toast(Disclosure.DECLINED_NOTE); refreshAll() }
        }
    }

    /**
     * Hands-free agreement: the disclosure is read aloud, then Vajra listens for "I agree" or "no thanks"
     * (only if the microphone is already allowed; otherwise the buttons work as usual).
     */
    private fun readAloudAndListen(dialog: android.app.Dialog, answer: (Boolean) -> Unit) {
        var tts: android.speech.tts.TextToSpeech? = null
        fun listen(): Unit = runOnUiThread {
            if (!dialog.isShowing || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
                !android.speech.SpeechRecognizer.isRecognitionAvailable(this)) return@runOnUiThread
            val sr = android.speech.SpeechRecognizer.createSpeechRecognizer(this)
            sr.setRecognitionListener(object : android.speech.RecognitionListener {
                override fun onResults(r: Bundle?) {
                    val said = r?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.joinToString(" ").orEmpty().lowercase()
                    sr.destroy()
                    when {
                        Regex("\\b(?:i agree|agree|yes|i accept|accept|haan)\\b").containsMatchIn(said) && !said.contains("don't") && !said.contains("not") -> answer(true)
                        Regex("\\b(?:no thanks|no|don't|do not|not now|nahi)\\b").containsMatchIn(said) -> answer(false)
                        else -> if (dialog.isShowing) listen()
                    }
                }
                override fun onError(e: Int) { sr.destroy(); if (dialog.isShowing) dialog.window?.decorView?.postDelayed({ listen() }, 500) }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            sr.startListening(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "en-IN"))
        }
        tts = android.speech.tts.TextToSpeech(this) { status ->
            if (status != android.speech.tts.TextToSpeech.SUCCESS) { listen(); return@TextToSpeech }
            val t = tts ?: return@TextToSpeech
            t.language = java.util.Locale("en", "IN")
            t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { if (id == "end") { listen(); t.shutdown() } }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { if (id == "end") listen() }
            })
            t.speak(Disclosure.TITLE, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "title")
            Disclosure.SECTIONS.forEachIndexed { i, (h, b) ->
                t.speak(h + ". " + b.replace("•", ""), android.speech.tts.TextToSpeech.QUEUE_ADD, null, "s$i")
            }
            t.speak("If you agree, say: I agree. Otherwise say: no thanks.", android.speech.tts.TextToSpeech.QUEUE_ADD, null, "end")
        }
        dialog.setOnDismissListener { runCatching { tts?.stop(); tts?.shutdown() } }
    }

    private fun refreshAll() {
        refreshHero(); refreshRecent(); refreshAi(); refreshSwarm(); refreshModel()
    }

    // ------------------------------------------------------------------ layout

    private fun buildUi(): View {
        ui = Ui(this)
        // Edge to edge: the aurora runs under the status and navigation bars.
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val padH = ui.px(18)
        col.setPadding(padH, ui.px(16), padH, ui.px(36))
        col.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(padH, insets.systemWindowInsetTop + ui.px(14), padH, insets.systemWindowInsetBottom + ui.px(36))
            insets
        }

        // Header: wordmark + one status pill.
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(ui.text("VAJRA", 30f, Ui.TEXT, ui.brand).apply { letterSpacing = 0.14f },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        statusPill = FrameLayout(this)
        header.addView(statusPill)
        col.addView(header)

        // Hero: the bubble itself, what state Vajra is in, and setup steps if any.
        val hero = ui.card(20, 8).apply { gravity = Gravity.CENTER_HORIZONTAL }
        orb = Orb(this, ui)
        hero.addView(orb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        heroTitle = ui.text("", 24f, Ui.TEXT, ui.medium).apply { gravity = Gravity.CENTER }
        heroSub = ui.text("", 14f, Ui.SUB).apply { gravity = Gravity.CENTER; setPadding(ui.px(8), ui.px(4), ui.px(8), 0) }
        hero.addView(heroTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        hero.addView(heroSub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        heroBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ui.px(14), 0, ui.px(12)) }
        hero.addView(heroBody, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(hero, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ui.px(16) })

        // Recent
        col.addView(ui.section("Recent"))
        val recent = ui.card(18, 6)
        recentList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        recent.addView(recentList)
        col.addView(recent)

        // Your AI
        col.addView(ui.section("Your AI"))
        aiCard = ui.card(18, 8)
        aiRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        aiDetails = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        aiCard.addView(aiRows)
        aiCard.addView(aiDetails)
        aiCard.addView(ui.sub("Only your command and the screen's text are sent. Keys and sign-ins stay on this phone.").apply {
            setPadding(0, ui.px(6), 0, ui.px(10))
        })
        col.addView(aiCard)

        // Swarm
        col.addView(ui.section("Which AI does what"))
        val swarm = ui.card(18, 12)
        swarm.addView(ui.sub("Tap an AI to switch it on or off. A switched-off AI is never used.").apply { setPadding(0, ui.px(6), 0, ui.px(4)) })
        swarmChips = FlowLayout(this, ui.px(8)).apply { setPadding(0, ui.px(4), 0, ui.px(8)) }
        swarm.addView(swarmChips)
        jobRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        swarm.addView(jobRows)
        swarm.addView(ui.space(8))
        swarm.addView(ui.glassButton("Use the recommended setup") { recommendedJobs() })
        swarm.addView(ui.space(6))
        swarm.addView(ui.toggleRow("Back each other up",
            "When an AI is slow or busy, another switched-on AI takes over. Off: only the AIs chosen above.", prefs.swarm) {
            prefs.swarm = it; refreshSwarm(); refreshHero()
        })
        swarmCount = ui.sub("").apply { setPadding(0, ui.px(8), 0, ui.px(10)) }
        swarm.addView(swarmCount)
        col.addView(swarm)

        // Thinking: where the work happens
        col.addView(ui.section("Thinking"))
        val think = ui.card(18, 14)
        val modes = listOf(Prefs.MODE_LOCAL_FIRST, Prefs.MODE_LOCAL_ONLY, Prefs.MODE_SERVER_ONLY)
        think.addView(Segmented(ui, listOf("Phone first", "Phone only", "AI only"), modes.indexOf(prefs.mode).coerceAtLeast(0)) { i ->
            prefs.mode = modes[i]; refreshSwarm(); refreshHero()
        })
        think.addView(ui.sub("Phone first: the phone's own model tries, your AI helps when it's stuck.").apply { setPadding(ui.px(4), ui.px(10), 0, ui.px(4)) })
        think.addView(ui.divider())
        modelRow = FrameLayout(this)
        think.addView(modelRow)
        think.addView(ui.toggleRow("Let the phone's model see the screen", "Screenshots never leave the phone.", prefs.vision) { prefs.vision = it })
        think.addView(ui.toggleRow("Let your AI see the screen", "Needed for new tasks: screenshots go only to the AI you chose, when a step needs them.", prefs.cloudScreenshots) { prefs.cloudScreenshots = it })
        col.addView(think)

        // Behaviour
        col.addView(ui.section("Behaviour"))
        val behave = ui.card(18, 6)
        behave.addView(ui.toggleRow("Floating bubble", "Shows Vajra over other apps.", prefs.bubble) {
            prefs.bubble = it; VajraService.instance?.setBubbleVisible(it)
        })
        behave.addView(ui.toggleRow("Read answers out loud", "Time, maths and summaries. Never \"done\".", prefs.speak) { prefs.speak = it })
        behave.addView(ui.toggleRow("Ask before sending a message", null, prefs.confirmSend) { prefs.confirmSend = it })
        behave.addView(ui.toggleRow("Hands-free", "Start listening by itself whenever Vajra starts, also after a restart. No tap needed.", prefs.handsFree) { prefs.handsFree = it })
        behave.addView(ui.toggleRow("Wake word", "Only act when you start with \"Vajra\".", prefs.wakeWord) { prefs.wakeWord = it })
        behave.addView(ui.toggleRow("Vajra Live",
            "One live Gemini session hears you, sees the screen, talks and acts, like Skydive. You can interrupt it. " +
                (if (prefs.readyFor(Providers.GEMINI)) "While it's on, your voice and screen stream to Google." else "Needs a Gemini key in Your AI."),
            prefs.liveMode) {
            prefs.liveMode = it
            toast("Mute and unmute the bubble to switch")
        })
        val ears = Stt.providers(prefs).map { Providers.info(it).name }
        behave.addView(ui.toggleRow("Hear me with AI",
            if (ears.isEmpty()) "Hears every word, names included. Needs a Groq (free, fastest), Mistral or Gemini key in Your AI."
            else "Your voice goes to ${ears.first()} to be written down" + (if (Providers.GROQ !in Stt.providers(prefs)) ". A free Groq key makes it faster." else ".") +
                " Off: the phone's own recogniser.", prefs.aiEars) {
            prefs.aiEars = it
            toast(if (it) "Mute and unmute the bubble to switch" else "Phone recogniser after the next mute")
        })
        behave.addView(ui.space(6))
        behave.addView(ui.glassButton("Change Vajra's voice") {
            val all = Speaker.voices()
            if (all.isEmpty()) { toast("No other voices on this phone"); return@glassButton }
            val next = all[(all.indexOf(prefs.voiceName) + 1) % all.size]
            prefs.voiceName = next
            Speaker.setVoice(next)
            Speaker.speak("This is Vajra. Voice ${all.indexOf(next) + 1} of ${all.size}.")
        })
        behave.addView(ui.space(6))
        col.addView(behave)

        // Debug log (folded away)
        col.addView(ui.section("Help us improve"))
        val debug = ui.card(18, 6)
        val logBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val showLog = ui.text("Show", 14f, Ui.BLUE, ui.medium)
        debug.addView(ui.listRow("≡", "Debug log", "Commands, steps and what Vajra saw. No screenshots.", showLog, Ui.SUB).apply {
            isClickable = true
            setOnClickListener {
                val open = logBox.visibility != View.VISIBLE
                logBox.visibility = if (open) View.VISIBLE else View.GONE
                showLog.text = if (open) "Hide" else "Show"
            }
        })
        logView = TextView(this).apply {
            textSize = 11.5f; typeface = Typeface.MONOSPACE; setTextColor(Ui.SUB); setLineSpacing(0f, 1.25f)
            setTextIsSelectable(true)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ui.pxf(16f); setColor(Color.argb(110, 0, 0, 0)) }
            setPadding(ui.px(14), ui.px(12), ui.px(14), ui.px(12))
            maxLines = 40
            hint = "Nothing yet."; setHintTextColor(Ui.FAINT)
        }
        logBox.addView(logView)
        logBox.addView(ui.space(10))
        logBox.addView(ui.row(
            ui.glassButton("Clear") { LogBus.clear(); logLines.clear(); logView.text = ""; refreshRecent() },
            ui.glassButton("Share") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Vajra debug log")
                    .putExtra(Intent.EXTRA_TEXT, LogBus.timed().joinToString("\n").takeLast(60000))
                startActivity(Intent.createChooser(send, "Share debug log"))
            },
        ))
        logBox.addView(ui.space(10))
        debug.addView(logBox)
        // Private log upload (off by default): the cleaned log goes to YOUR private GitHub repository every 10 minutes.
        debug.addView(ui.divider())
        debug.addView(ui.toggleRow("Send my log privately",
            "Every 10 minutes the log goes to your own private GitHub repository. PINs, passwords, codes, numbers, emails and message words are removed first.",
            prefs.logUpload) { prefs.logUpload = it })
        val logRepo = ui.field("Your private repository, e.g. yourname/vajra-logs", prefs.logRepo)
        val logToken = ui.field("Token that can write to it", prefs.logToken, secret = true)
        debug.addView(logRepo); debug.addView(ui.space(6)); debug.addView(logToken); debug.addView(ui.space(8))
        debug.addView(ui.row(
            ui.glassButton("Save") { prefs.logRepo = logRepo.text.toString(); prefs.logToken = logToken.text.toString(); toast("Saved") },
            ui.glassButton("Send now") {
                prefs.logRepo = logRepo.text.toString(); prefs.logToken = logToken.text.toString()
                Thread { val r = try { LogUpload.upload(this) } catch (e: Exception) { "Failed: ${e.message?.take(60)}" }; runOnUiThread { toast(r) } }.start()
            },
        ))
        debug.addView(ui.space(10))
        col.addView(debug)

        col.addView(ui.text("Open source · your keys stay on this phone", 12f, Ui.FAINT).apply {
            gravity = Gravity.CENTER; setPadding(0, ui.px(24), 0, 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        scroller = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        // Content scrolls under a soft fade at the top, so it never collides with the clock and icons.
        val topFade = View(this).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Ui.alpha(Ui.NIGHT2, 0.96f), Ui.alpha(Ui.NIGHT2, 0.75f), Color.TRANSPARENT))
            isClickable = false
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Ui.NIGHT)
            addView(Aurora(this@MainActivity), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(scroller, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(topFade, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.px(48)))
        }
        root.setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            topFade.layoutParams = topFade.layoutParams.apply { height = insets.systemWindowInsetTop + ui.px(20) }
            insets
        }
        return root
    }

    // ------------------------------------------------------------------ hero + guided setup

    private fun hands() = VajraService.instance != null
    private fun voice() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private fun brain() = LocalModel.isDownloaded(this) || prefs.isConfigured
    private fun aiName() = if (Swarm.active(this, prefs)) "Swarm · ${Swarm.members(this, prefs).size} AIs"
        else if (prefs.isConfigured && prefs.mode != Prefs.MODE_LOCAL_ONLY) Providers.label(prefs.provider).substringBefore(" (")
        else "On-phone model"

    private fun refreshHero() {
        if (!::orb.isInitialized) return
        val steps = listOf(hands(), voice(), brain())
        val left = steps.count { !it }
        orb.ready = left == 0
        heroTitle.text = when (left) { 0 -> "Ready when you are"; 1 -> "One step left"; else -> "$left steps to set up" }
        heroSub.text = if (left == 0) (if (prefs.handsFree) "Just speak. Say \"stop\" to stop it. Settings work by voice too, like \"turn on wake word\"."
            else "Tap the bubble and speak. Double-tap it to type.")
            else "Vajra needs these to work for you."
        statusPill.removeAllViews()
        statusPill.addView(if (left == 0) ui.pill("Ready", Ui.GOOD) else ui.pill("Setup", Ui.BLUE))

        heroBody.removeAllViews()
        if (left == 0) {
            val chips = FlowLayout(this, ui.px(8))
            chips.addView(ui.pill("Can tap", Ui.GOOD)); chips.addView(ui.pill("Can hear", Ui.GOOD)); chips.addView(ui.pill(aiName(), Ui.BLUE))
            heroBody.addView(FrameLayout(this).apply { addView(chips, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)) })
            return
        }
        fun step(done: Boolean, icon: String, title: String, sub: String, action: String, go: () -> Unit) {
            heroBody.addView(ui.listRow(if (done) "✓" else icon, title, if (done) "Done" else sub,
                if (done) null else ui.glassButton(action) { go() }.apply { minHeight = ui.px(40) },
                if (done) Ui.GOOD else Ui.BLUE))
        }
        step(hands() && prefs.agreed, "1", "Let Vajra tap and type", "Read what Vajra reads, then turn it on", "Turn on") {
            showDisclosure()
        }
        step(voice(), "2", "Let Vajra hear you", "Allow the microphone", "Allow") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_REQUEST)
        }
        step(brain(), "3", "Give Vajra a brain", "Choose an AI below", "Choose") {
            scroller.post { scroller.smoothScrollTo(0, (aiCard.parent as View).top + aiCard.top - ui.px(60)) }
        }
    }

    // ------------------------------------------------------------------ recent (like Freefall's list)

    private fun refreshRecent() {
        if (!::recentList.isInitialized) return
        recentList.removeAllViews()
        val entries = RecentText.parse(LogBus.all(), 5)
        if (entries.isEmpty()) {
            recentList.addView(ui.listRow("◌", "Nothing yet", "Try: \"open YouTube and play lofi\"", null, Ui.SUB))
            return
        }
        entries.forEachIndexed { i, e ->
            if (i > 0) recentList.addView(ui.divider())
            val running = e.ok == null && agent.running && i == 0
            val (icon, tint) = when {
                running -> "…" to Ui.BLUE
                e.ok == true -> "✓" to Ui.GOOD
                e.ok == false -> "✕" to Ui.BAD
                else -> "–" to Ui.SUB
            }
            val sub = when {
                running -> "Working…"
                e.result.isBlank() -> "Stopped"
                else -> e.result.take(90) + (RecentText.time(e.ms).takeIf { it.isNotEmpty() }?.let { "  ·  $it" } ?: "")
            }
            recentList.addView(ui.listRow(icon, e.command.replaceFirstChar { it.uppercase() }, sub, null, tint))
        }
    }

    // ------------------------------------------------------------------ AI choice


    private fun refreshAi() {
        if (!::aiRows.isInitialized) return
        aiRows.removeAllViews()
        // Connected AIs first, then the ones you could add.
        Providers.ALL.sortedBy { if (prefs.readyFor(it) || it == prefs.provider) 0 else 1 }.forEachIndexed { i, p ->
            if (i > 0) aiRows.addView(ui.divider())
            val name = Providers.label(p).substringBefore(" (")
            val detail = Providers.label(p).substringAfter(" (", "").removeSuffix(")")
            val chosen = prefs.provider == p
            val trailing: View = when {
                chosen && prefs.readyFor(p) -> ui.pill("Main", Ui.BLUE)
                chosen -> ui.pill("Set up below", Ui.BLUE)
                prefs.readyFor(p) -> ui.pill("Connected", Ui.GOOD)
                else -> ui.text("›", 22f, Ui.FAINT)
            }
            aiRows.addView(ui.listRow(Providers.info(p).icon, name, detail, trailing, if (chosen) Ui.BLUE else Ui.SUB).apply {
                isClickable = true
                background = if (chosen) android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = ui.pxf(16f); setColor(Ui.alpha(Ui.BLUE, 0.08f))
                } else null
                setPadding(ui.px(8), ui.px(10), ui.px(8), ui.px(10))
                setOnClickListener {
                    if (prefs.provider != p) { prefs.provider = p; it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK) }
                    refreshAi(); refreshHero(); refreshSwarm()
                }
            })
        }
        showDetails(prefs.provider)
    }

    private fun showDetails(p: String) {
        aiDetails.removeAllViews()
        aiDetails.setPadding(0, ui.px(8), 0, ui.px(4))
        when (p) {
            Providers.FREE -> aiDetails.addView(ui.sub(
                if (Providers.freeUrl.isEmpty()) "Vajra Free isn't switched on in this build yet. Pick another AI for now."
                else "Free, no sign-in: a Qwen model on Vajra's server, with a fair-use limit per phone. Text only."))
            Providers.CHATGPT -> {
                val signedIn = prefs.chatgptRefresh.isNotBlank() || prefs.chatgptAccess.isNotBlank()
                aiDetails.addView(ui.sub(if (signedIn) "Signed in" + (prefs.chatgptEmail.takeIf { it.isNotBlank() }?.let { " as $it" } ?: "") +
                    (prefs.modelFor(Providers.CHATGPT).takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                    else "Uses your ChatGPT Plus or Pro plan. No API key needed.").apply { setTextColor(if (signedIn) Ui.GOOD else Ui.SUB) })
                aiDetails.addView(ui.space(12))
                aiDetails.addView(if (!signedIn) ui.primary("Sign in with ChatGPT") {
                    toast("Opening ChatGPT sign-in…")
                    ChatGptSignIn.start(applicationContext, prefs) { problem ->
                        runOnUiThread {
                            refreshAi(); refreshHero(); refreshSwarm()
                            toast(problem ?: "Signed in with ChatGPT")
                            addLog(problem?.let { "ChatGPT sign-in: $it" } ?: "Signed in with ChatGPT")
                        }
                    }
                } else ui.glassButton("Sign out") { prefs.chatgptSignOut(); refreshAi(); refreshHero(); refreshSwarm(); toast("Signed out") })
            }
            else -> {
                val name = Providers.label(p).substringBefore(" (")
                Providers.keyHelp(p).takeIf { it.isNotBlank() }?.let { aiDetails.addView(ui.sub(it)); aiDetails.addView(ui.space(12)) }
                if (p == Providers.OPENROUTER) {
                    aiDetails.addView(ui.primary(if (prefs.readyFor(p)) "Signed in with OpenRouter ✓" else "Sign in with OpenRouter") {
                        toast("Opening OpenRouter sign-in…")
                        OpenRouterSignIn.start(applicationContext, prefs) { problem ->
                            runOnUiThread {
                                refreshAi(); refreshHero(); refreshSwarm()
                                toast(problem ?: "Connected to OpenRouter")
                                addLog(problem?.let { "OpenRouter sign-in: $it" } ?: "Signed in with OpenRouter")
                            }
                        }
                    })
                    aiDetails.addView(ui.sub("or paste a key:").apply { setPadding(0, ui.px(10), 0, ui.px(6)) })
                }
                Providers.keyUrl(p)?.let { url ->
                    aiDetails.addView(ui.primary(if (p == Providers.GEMINI) "Get my free Gemini key" else "Get my $name key") {
                        waitingForKey = p
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    })
                    aiDetails.addView(ui.space(12))
                }
                val url = if (p == Providers.CUSTOM) ui.field("Server address, ending in /v1", prefs.baseUrl) else null
                val key = ui.field("API key", prefs.keyFor(p), secret = true)
                val model = ui.field("Model", prefs.modelFor(p))
                url?.let { aiDetails.addView(it); aiDetails.addView(ui.space(8)) }
                aiDetails.addView(key); aiDetails.addView(ui.space(8))
                aiDetails.addView(model); aiDetails.addView(ui.space(12))
                aiDetails.addView(ui.glassButton("Save") {
                    url?.let { prefs.baseUrl = it.text.toString() }
                    prefs.setKeyFor(p, key.text.toString())
                    prefs.setModelFor(p, model.text.toString())
                    keyAdded(p)
                    refreshAi(); refreshHero(); refreshSwarm()
                    toast("Saved")
                    // Ask the provider which models it has and pick a strong and a fast one automatically.
                    Thread { Conductor.autoPickModels(prefs, p)?.let { note -> runOnUiThread { toast(note); refreshAi() } } }.start()
                })
            }
        }
    }

    // The clipboard can only be read while Vajra has focus, so check when the window gets it back.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) { pickUpCopiedKey(); refreshHero() }
    }

    /** After "Get my key": if a key for that AI was copied, save it so nobody has to paste or type it. */
    private fun pickUpCopiedKey() {
        // (If Android closed Vajra while you were in the browser, the chosen AI without a key is used.)
        val p = waitingForKey ?: prefs.provider.takeIf { Providers.keyUrl(it) != null && prefs.keyFor(it).isEmpty() } ?: return
        val pattern = Providers.keyPattern(p) ?: return
        val clip = (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip ?: return
        val text = (0 until clip.itemCount).joinToString(" ") { clip.getItemAt(it).coerceToText(this).toString() }
        val key = pattern.find(text)?.value ?: return
        waitingForKey = null
        if (key == prefs.keyFor(p)) return
        prefs.setKeyFor(p, key)
        prefs.provider = p
        keyAdded(p)
        refreshAll()
        val name = Providers.label(p).substringBefore(" (")
        toast("$name key added. You're ready.")
        addLog("$name key added from the clipboard")
    }

    // ------------------------------------------------------------------ swarm

    private fun refreshSwarm() {
        if (!::swarmChips.isInitialized) return
        swarmChips.removeAllViews()
        refreshJobs()
        // Every AI is listed (Dec 20 2026: only the ones with a key were, so Gemini, Groq... vanished when their keys did).
        // Set up first; the rest faint with "+": tapping one opens its key form.
        val all = Providers.ALL.filter { prefs.readyFor(it) } +
            Providers.ALL.filter { !prefs.readyFor(it) && it != Providers.FREE && it != Providers.CUSTOM } + Swarm.PHONE
        for (m in all) {
            val ready = if (m == Swarm.PHONE) LocalModel.isDownloaded(this) else prefs.readyFor(m)
            val picked = m in prefs.swarmMembers
            val label = if (m == Swarm.PHONE) "On-phone" else Providers.label(m).substringBefore(" (")
            swarmChips.addView(ui.text(if (picked && ready) "✓  $label" else if (!ready && m != Swarm.PHONE) "+  $label" else label, 13.5f,
                when { !ready -> Ui.FAINT; picked -> Ui.TEXT; else -> Ui.SUB }, ui.medium).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = ui.pxf(100f)
                    if (picked && ready) { setColor(Ui.alpha(Ui.BLUE, 0.22f)); setStroke(ui.px(1), Ui.alpha(Ui.BLUE, 0.6f)) }
                    else { setColor(Ui.white(0.05f)); setStroke(ui.px(1), Ui.white(0.10f)) }
                }
                setPadding(ui.px(14), ui.px(8), ui.px(14), ui.px(8))
                isClickable = true
                setOnClickListener {
                    if (!ready) { if (m == Swarm.PHONE) toast("Download the on-phone model first") else openKeyForm(m); return@setOnClickListener }
                    prefs.swarmMembers = if (picked) prefs.swarmMembers - m else prefs.swarmMembers + m
                    it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                    refreshSwarm(); refreshHero()
                }
            })
        }
        val c = Conductor(this, prefs)
        val n = c.connected().size
        swarmCount.text = if (n == 0) "No AI switched on. Set one up in Your AI." else if (prefs.swarm && n >= 2) "$n AIs can back each other up." else ""
        swarmCount.setTextColor(Ui.SUB)
    }

    // ------------------------------------------------------------------ on-phone model

    private fun refreshModel(progress: String? = null) {
        if (!::modelRow.isInitialized) return
        modelRow.removeAllViews()
        val downloaded = LocalModel.isDownloaded(this)
        val status = progress ?: when {
            LocalModel.downloading -> "Downloading…"
            downloaded -> "Gemma 4 E2B · " + if (LocalModel.isLoaded) "running on ${LocalModel.backendName}" else "loads when Vajra starts"
            else -> "Works offline. 2.6 GB, use Wi-Fi."
        } + if (downloaded) "\n${Recipes(this).count()} saved routines · ${Training.count(this)} examples learned" else ""
        val action = when {
            LocalModel.downloading || progress != null -> null
            downloaded -> ui.glassButton("Delete", Ui.BAD) {
                if (agent.running) toast("Wait for the current task to finish") else {
                    LocalModel.delete(this); refreshAll(); toast("Deleted")
                }
            }
            else -> ui.glassButton("Download") { downloadModel() }
        }
        modelRow.addView(ui.listRow("◆", "On-phone model", status, action?.apply { minHeight = ui.px(40) }, if (downloaded) Ui.GOOD else Ui.BLUE))
    }

    private fun downloadModel() {
        if (LocalModel.isDownloaded(this)) { toast("Already downloaded"); return }
        if (LocalModel.downloading) { toast("Already downloading"); return }
        addLog("Downloading the on-device model... keep Vajra open.")
        refreshModel("Starting download…")
        Thread {
            try {
                LocalModel.download(this) { done, total ->
                    val pct = if (total > 0) done * 100 / total else 0
                    runOnUiThread { refreshModel("Downloading · $pct%  (${done / 1_000_000} of ${total / 1_000_000} MB)") }
                }
                runOnUiThread { addLog("Model downloaded."); refreshAll() }
            } catch (e: Exception) {
                runOnUiThread {
                    addLog("Download stopped: ${e.message}. Tap Download again to resume.")
                    refreshModel()
                }
            }
        }.start()
    }

    // ------------------------------------------------------------------ misc

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshHero()
    }

    private fun addLog(line: String) {
        logLines.addLast(line)
        while (logLines.size > 200) logLines.removeFirst()
        if (::logView.isInitialized) logView.text = logLines.takeLast(40).joinToString("\n")
        if (line.startsWith("Command: ") || line.startsWith("Result: ")) refreshRecent()
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    companion object {
        private const val MIC_REQUEST = 43
    }
}
