package com.vajra.agent

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Settings, command box, voice button and a log of what Vajra did. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var agent: Agent
    private lateinit var serviceStatus: TextView
    private lateinit var commandBox: EditText
    private lateinit var logView: TextView
    private lateinit var modelStatus: TextView
    private lateinit var ui: Ui
    private lateinit var prongBar: ProngBar
    private lateinit var scroller: ScrollView
    private lateinit var aiSection: View
    private lateinit var swarmCount: TextView
    private var swarmChecks: List<CheckBox> = emptyList()
    private val logLines = ArrayDeque<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        agent = Agent.get(this)
        setContentView(buildUi())
        LogBus.all().forEach { addLog(it) }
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
        refreshStatus()
        refreshModelStatus()
        refreshSwarm()
    }

    private fun buildUi(): ScrollView {
        ui = Ui(this)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.px(18), ui.px(22), ui.px(18), ui.px(40))
        }

        // --- Masthead: wordmark + the three prongs (what's ready) ---
        val mast = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        mast.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "VAJRA"; typeface = ui.displayFace; textSize = 40f; letterSpacing = 0.22f; setTextColor(Ui.SILVER)
            })
            addView(ui.body("Your phone, by voice.", Ui.ASH, 14f))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(mast)
        prongBar = ProngBar(this, ui).apply {
            onTap = { i ->
                when (i) {
                    0 -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    1 -> requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_REQUEST)
                    else -> scroller.post { scroller.smoothScrollTo(0, aiSection.top) }
                }
            }
        }
        col.addView(prongBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = ui.px(18) })
        serviceStatus = ui.note("")
        col.addView(serviceStatus)

        // --- Command ---
        col.addView(ui.title("Command"))
        val command = ui.card()
        commandBox = ui.field("Say or type: open YouTube and play lofi", "", lines = 2)
        command.addView(commandBox)
        command.addView(ui.space(12))
        command.addView(ui.row(
            ui.primary("Speak") { startVoice() },
            ui.ghost("Run") { runCommand(commandBox.text.toString()) },
            ui.ghost("Stop", Ui.EMBER) { agent.stop() },
        ))
        command.addView(ui.note("Bubble: tap = listen · double-tap = type · hold = settings").apply { setPadding(0, ui.px(10), 0, 0) })
        col.addView(command)

        // --- Your AI ---
        aiSection = ui.title("Your AI")
        col.addView(aiSection)
        val ai = ui.card()
        ai.addView(ui.note("Thinks for Vajra when the phone can't do a job alone. Only your command and the screen's text are sent, plus screenshots if you allow it. Keys and sign-ins stay on this phone."))
        val providers = RadioGroup(this)
        Providers.ALL.forEachIndexed { i, p ->
            val rb = ui.radio(2000 + i, providerLine(p))
            providers.addView(rb)
            if (prefs.provider == p) providers.check(rb.id)
        }
        ai.addView(providers)
        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ui.px(4), 0, 0) }
        ai.addView(details)

        fun showDetails(p: String) {
            details.removeAllViews()
            when (p) {
                Providers.FREE -> details.addView(ui.note(
                    if (Providers.freeUrl.isEmpty()) "Vajra Free isn't switched on in this build yet. Pick another AI for now."
                    else "Free, no sign-in: a Qwen model on Vajra's server, with a fair-use limit per phone. Text only. For harder jobs, pick your own AI."
                ))
                Providers.CHATGPT -> {
                    val status = ui.body("", Ui.SILVER, 14f)
                    fun refresh() {
                        val signedIn = prefs.chatgptRefresh.isNotBlank() || prefs.chatgptAccess.isNotBlank()
                        status.text = if (signedIn) "Signed in" + (prefs.chatgptEmail.takeIf { it.isNotBlank() }?.let { " as $it" } ?: "") +
                            (prefs.modelFor(Providers.CHATGPT).takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                        else "Uses your ChatGPT Plus or Pro plan. No API key needed."
                        status.setTextColor(if (signedIn) Ui.LIVE else Ui.ASH)
                    }
                    refresh()
                    details.addView(status)
                    details.addView(ui.space(10))
                    details.addView(ui.row(
                        ui.primary("Sign in") {
                            toast("Opening ChatGPT sign-in…")
                            ChatGptSignIn.start(applicationContext, prefs) { problem ->
                                runOnUiThread {
                                    refresh(); refreshStatus(); refreshProviderLines(providers)
                                    toast(problem ?: "Signed in with ChatGPT")
                                    addLog(problem?.let { "ChatGPT sign-in: $it" } ?: "Signed in with ChatGPT")
                                }
                            }
                        },
                        ui.ghost("Sign out") { prefs.chatgptSignOut(); refresh(); refreshStatus(); refreshProviderLines(providers); toast("Signed out") },
                    ))
                }
                else -> {
                    Providers.keyHelp(p).takeIf { it.isNotBlank() }?.let { details.addView(ui.note(it)) }
                    val url = if (p == Providers.CUSTOM) ui.field("Server address, ending in /v1", prefs.baseUrl) else null
                    val key = ui.field("API key", prefs.keyFor(p), secret = true)
                    val model = ui.field("Model", prefs.modelFor(p))
                    url?.let { details.addView(it); details.addView(ui.space(8)) }
                    details.addView(key); details.addView(ui.space(8))
                    details.addView(model); details.addView(ui.space(10))
                    details.addView(ui.primary("Save") {
                        url?.let { prefs.baseUrl = it.text.toString() }
                        prefs.setKeyFor(p, key.text.toString())
                        prefs.setModelFor(p, model.text.toString())
                        refreshStatus(); refreshProviderLines(providers)
                        toast("Saved")
                    })
                }
            }
        }
        showDetails(prefs.provider)
        providers.setOnCheckedChangeListener { _, checkedId ->
            Providers.ALL.getOrNull(checkedId - 2000)?.let { prefs.provider = it; showDetails(it); refreshStatus() }
        }
        ai.addView(ui.space(6))
        ai.addView(ui.switchRow("Send screenshots to the cloud AI", "Lets it see icons and pictures. Off: screenshots stay on the phone.", prefs.cloudScreenshots) { prefs.cloudScreenshots = it })
        col.addView(ai)

        // --- Swarm ---
        col.addView(ui.title("Swarm"))
        val swarm = ui.card()
        swarmCount = ui.note("")
        swarm.addView(ui.switchRow("Swarm mode",
            "Several AIs work at once: they race to plan and the fastest starts doing it; long pages and chats are split between them and read in parallel. Say \"turn on swarm mode\".",
            prefs.swarm) { prefs.swarm = it; refreshSwarm() })
        val members = (Providers.ALL + Swarm.PHONE)
        swarmChecks = members.map { m ->
            ui.check(Swarm.label(m), m in prefs.swarmMembers) { on ->
                prefs.swarmMembers = if (on) prefs.swarmMembers + m else prefs.swarmMembers - m
                refreshSwarm()
            }.also { it.tag = m; swarm.addView(it) }
        }
        swarm.addView(swarmCount)
        col.addView(swarm)

        // --- Behaviour ---
        col.addView(ui.title("Behaviour"))
        val behave = ui.card()
        behave.addView(ui.switchRow("Floating bubble", "Shows Vajra over other apps.", prefs.bubble) {
            prefs.bubble = it; VajraService.instance?.setBubbleVisible(it)
        })
        behave.addView(ui.switchRow("Read answers out loud", "Time, maths and summaries. Never \"done\".", prefs.speak) { prefs.speak = it })
        behave.addView(ui.switchRow("Ask before sending a message", null, prefs.confirmSend) { prefs.confirmSend = it })
        behave.addView(ui.switchRow("Wake word", "Only act when you start with \"Vajra\".", prefs.wakeWord) { prefs.wakeWord = it })
        col.addView(behave)

        // --- On-phone model ---
        col.addView(ui.title("On-phone model"))
        val local = ui.card()
        modelStatus = ui.body("", Ui.SILVER, 14f)
        local.addView(modelStatus)
        local.addView(ui.space(12))
        local.addView(ui.row(
            ui.ghost("Download 2.6 GB") { downloadModel() },
            ui.ghost("Delete", Ui.EMBER) {
                if (agent.running) toast("Stop the current command first") else {
                    LocalModel.delete(this); refreshModelStatus(); refreshStatus(); toast("Deleted")
                }
            },
        ))
        local.addView(ui.space(6))
        local.addView(ui.switchRow("Let it see the screen", "Screenshots stay on the phone.", prefs.vision) { prefs.vision = it })
        val modes = RadioGroup(this)
        val choices = listOf(
            Prefs.MODE_LOCAL_FIRST to "Phone first, your AI if stuck",
            Prefs.MODE_LOCAL_ONLY to "Phone only (offline)",
            Prefs.MODE_SERVER_ONLY to "Your AI only",
        )
        choices.forEachIndexed { i, (value, label) ->
            val rb = ui.radio(1000 + i, label)
            modes.addView(rb)
            if (prefs.mode == value) modes.check(rb.id)
        }
        modes.setOnCheckedChangeListener { _, checkedId ->
            choices.getOrNull(checkedId - 1000)?.let { prefs.mode = it.first; refreshSwarm() }
        }
        local.addView(modes)
        col.addView(local)

        // --- Activity ---
        col.addView(ui.title("Activity"))
        logView = TextView(this).apply {
            textSize = 12f
            setTextIsSelectable(true)
            typeface = Typeface.MONOSPACE
            setTextColor(Ui.ASH)
            setLineSpacing(0f, 1.2f)
            background = ui.rounded(Color.parseColor("#12161A"), 14, Ui.SEAM)
            setPadding(ui.px(14), ui.px(12), ui.px(14), ui.px(12))
            hint = "Nothing yet. Commands and steps appear here."
            setHintTextColor(Ui.ASH)
        }
        col.addView(logView)
        col.addView(ui.space(10))
        col.addView(ui.row(
            ui.ghost("Clear") { LogBus.clear(); logLines.clear(); logView.text = "" },
            ui.ghost("Share debug log") {
                // Text only: commands, steps and the on-screen buttons Vajra saw (no screenshots).
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Vajra debug log")
                    .putExtra(Intent.EXTRA_TEXT, LogBus.all().joinToString("\n").takeLast(60000))
                startActivity(Intent.createChooser(send, "Share debug log"))
            },
        ))

        scroller = ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        refreshSwarm()
        return scroller
    }

    /** "Claude" on the first line, what it needs and whether it's ready on the second. */
    private fun providerLine(p: String): CharSequence {
        val full = Providers.label(p)
        val name = full.substringBefore(" (")
        val detail = full.substringAfter(" (", "").removeSuffix(")")
        val ready = prefs.readyFor(p)
        val second = listOf(detail, if (ready) "ready" else null).filter { !it.isNullOrBlank() }.joinToString(" · ")
        val sb = android.text.SpannableStringBuilder(name)
        if (second.isNotBlank()) {
            val start = sb.length
            sb.append("\n").append(second)
            sb.setSpan(android.text.style.ForegroundColorSpan(if (ready) Ui.LIVE else Ui.ASH), start, sb.length, 0)
            sb.setSpan(android.text.style.RelativeSizeSpan(0.85f), start, sb.length, 0)
        }
        return sb
    }

    private fun refreshProviderLines(group: RadioGroup) {
        Providers.ALL.forEachIndexed { i, p -> group.findViewById<RadioButton>(2000 + i)?.text = providerLine(p) }
        refreshSwarm()
    }

    private fun refreshSwarm() {
        if (!::swarmCount.isInitialized) return
        swarmChecks.forEach { cb ->
            val m = cb.tag as String
            val ready = if (m == Swarm.PHONE) LocalModel.isDownloaded(this) else prefs.readyFor(m)
            cb.alpha = if (ready) 1f else 0.45f
            cb.text = Swarm.label(m) + if (ready) "" else if (m == Swarm.PHONE) "  · not downloaded" else "  · not set up"
        }
        val n = Swarm.members(this, prefs).size
        swarmCount.text = when {
            n >= 2 -> "$n AIs ready to work together."
            else -> "Needs at least two AIs set up (now $n). Add a key above, or download the on-phone model."
        }
        swarmCount.setTextColor(if (n >= 2) Ui.LIVE else Ui.ASH)
    }

    /** Lights the three prongs: can it tap, can it hear, can it think. */
    private fun refreshStatus() {
        if (!::prongBar.isInitialized) return
        val hands = VajraService.instance != null
        val voice = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val brain = LocalModel.isDownloaded(this) || prefs.isConfigured
        prongBar.prongs = listOf(
            ProngBar.Prong("Hands", hands, if (hands) "Ready" else "Turn on"),
            ProngBar.Prong("Voice", voice, if (voice) "Ready" else "Allow mic"),
            ProngBar.Prong("Brain", brain, if (brain) (if (Swarm.active(this, prefs)) "Swarm" else "Ready") else "Choose AI"),
        )
        serviceStatus.text = when {
            !hands -> "Tap HANDS, then turn on Vajra in Accessibility so it can tap and type for you."
            !voice -> "Tap VOICE to let Vajra hear you."
            !brain -> "Tap BRAIN to choose an AI, or download the on-phone model."
            else -> ""
        }
        serviceStatus.visibility = if (serviceStatus.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun runCommand(command: String) {
        val c = command.trim()
        when {
            c.isEmpty() -> toast("Type or speak a command first")
            !LocalModel.isDownloaded(this) && !prefs.isConfigured ->
                toast("Download the on-device model, or choose an AI in settings")
            LocalModel.downloading -> toast("Wait for the model download to finish")
            VajraService.instance == null -> toast("Turn on the Vajra accessibility service first")
            else -> agent.start(c, goHome = true)
        }
    }

    // Voice input through the phone's speech recogniser (offline if available).
    private fun startVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Tell Vajra what to do")
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, VOICE_REQUEST)
        } catch (e: ActivityNotFoundException) {
            toast("No speech recogniser on this phone")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VOICE_REQUEST && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                commandBox.setText(spoken)
                runCommand(spoken)
            }
        }
    }

    private fun refreshModelStatus() {
        if (!::modelStatus.isInitialized) return
        modelStatus.text = when {
            LocalModel.downloading -> "Downloading..."
            LocalModel.isDownloaded(this) ->
                "Downloaded (Gemma 4 E2B). " + if (LocalModel.isLoaded)
                    "Loaded on ${LocalModel.backendName}." + (if (LocalModel.hasVision) " Can see images." else " Text only.")
                else "Loads when Vajra starts."
            else -> "Not downloaded. Vajra uses your AI instead."
        } + "\nSaved recipes: ${Recipes(this).count()}  ·  Training examples: ${Training.count(this)}"
    }

    private fun downloadModel() {
        if (LocalModel.isDownloaded(this)) { toast("Already downloaded"); return }
        if (LocalModel.downloading) { toast("Already downloading"); return }
        addLog("Downloading the on-device model... keep Vajra open.")
        Thread {
            try {
                LocalModel.download(this) { done, total ->
                    val pct = if (total > 0) done * 100 / total else 0
                    runOnUiThread {
                        modelStatus.text = "Downloading: ${done / 1_000_000} MB of ${total / 1_000_000} MB ($pct%)"
                    }
                }
                runOnUiThread { addLog("Model downloaded."); refreshModelStatus(); refreshStatus(); refreshSwarm() }
            } catch (e: Exception) {
                runOnUiThread {
                    addLog("Download stopped: ${e.message}. Tap Download again to resume.")
                    refreshModelStatus()
                }
            }
        }.start()
    }

    private fun addLog(line: String) {
        logLines.addLast(line)
        while (logLines.size > 200) logLines.removeFirst()
        logView.text = logLines.joinToString("\n")
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    companion object {
        private const val VOICE_REQUEST = 42
        private const val MIC_REQUEST = 43
    }
}
