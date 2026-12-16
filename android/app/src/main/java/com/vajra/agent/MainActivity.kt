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
        val on = VajraService.instance != null
        serviceStatus.text = if (on) "Accessibility service: ON" else
            "Accessibility service: OFF (tap the button below to turn it on)"
        refreshModelStatus()
    }

    private fun buildUi(): ScrollView {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun heading(t: String) = TextView(this).apply {
            text = t; textSize = 18f; setTypeface(typeface, Typeface.BOLD)
            setPadding(0, pad, 0, pad / 2)
        }
        fun field(hint: String, value: String, secret: Boolean = false) = EditText(this).apply {
            this.hint = hint
            setText(value)
            inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        fun button(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t; setOnClickListener { onClick() }
        }

        col.addView(ImageView(this).apply {
            setImageResource(R.drawable.vajra_logo)
            adjustViewBounds = true
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pad * 9))
        col.addView(TextView(this).apply {
            text = "Tap the floating bubble to start or stop listening; double-tap it to type."
            setPadding(0, pad / 2, 0, 0)
        })

        // --- Command ---
        col.addView(heading("Command"))
        commandBox = EditText(this).apply {
            hint = "e.g. open YouTube and search for Mumbai weather"
            minLines = 2
        }
        col.addView(commandBox)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(button("Run") { runCommand(commandBox.text.toString()) })
        row.addView(button("Speak") { startVoice() })
        row.addView(button("Stop") { agent.stop() })
        col.addView(row)

        // --- Accessibility ---
        col.addView(heading("Setup"))
        serviceStatus = TextView(this)
        col.addView(serviceStatus)
        col.addView(button("Open accessibility settings") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        col.addView(CheckBox(this).apply {
            text = "Show the floating Vajra bubble over other apps"
            isChecked = prefs.bubble
            setOnCheckedChangeListener { _, on ->
                prefs.bubble = on
                VajraService.instance?.setBubbleVisible(on)
            }
        })

        col.addView(CheckBox(this).apply {
            text = "Read answers out loud (time, maths, summaries — never \"done\")"
            isChecked = prefs.speak
            setOnCheckedChangeListener { _, on -> prefs.speak = on }
        })
        col.addView(CheckBox(this).apply {
            text = "Ask me before sending a message"
            isChecked = prefs.confirmSend
            setOnCheckedChangeListener { _, on -> prefs.confirmSend = on }
        })
        col.addView(CheckBox(this).apply {
            text = "Only act when I start with \"Vajra\" (ignores other talk around you)"
            isChecked = prefs.wakeWord
            setOnCheckedChangeListener { _, on -> prefs.wakeWord = on }
        })
        col.addView(TextView(this).apply {
            text = "Bubble: tap = listen on/off (blue = listening, red = muted) · double-tap = type a command"
            setPadding(0, pad / 2, 0, 0)
        })

        // --- On-device model ---
        col.addView(heading("On-device model"))
        modelStatus = TextView(this)
        col.addView(modelStatus)
        col.addView(button("Download on-device model (2.6 GB, use Wi-Fi)") { downloadModel() })
        col.addView(button("Delete on-device model") {
            if (agent.running) toast("Stop the current command first") else {
                LocalModel.delete(this); refreshModelStatus(); toast("Deleted")
            }
        })
        col.addView(CheckBox(this).apply {
            text = "Let the on-device model see the screen (screenshots stay on the phone)"
            isChecked = prefs.vision
            setOnCheckedChangeListener { _, on -> prefs.vision = on }
        })
        val modes = RadioGroup(this)
        val choices = listOf(
            Prefs.MODE_LOCAL_FIRST to "Phone first, server if stuck (recommended)",
            Prefs.MODE_LOCAL_ONLY to "Phone only (fully offline)",
            Prefs.MODE_SERVER_ONLY to "Server only",
        )
        choices.forEachIndexed { i, (value, label) ->
            val rb = RadioButton(this).apply { id = 1000 + i; text = label }
            modes.addView(rb)
            if (prefs.mode == value) modes.check(rb.id)
        }
        modes.setOnCheckedChangeListener { _, checkedId ->
            choices.getOrNull(checkedId - 1000)?.let { prefs.mode = it.first }
        }
        col.addView(modes)

        // --- Setup ---
        col.addView(heading("Cloud AI (backup when the phone gets stuck)"))
        col.addView(TextView(this).apply {
            text = "Free option: Google Gemini. Get a free key at aistudio.google.com/apikey, tap the button below, " +
                "paste the key and Save. Note: on the free plan Google may use what's sent to improve its products. " +
                "Only the command and the screen's text are sent, plus screenshots if you tick the box."
            textSize = 13f
        })
        val url = field("Server URL (ends in /v1)", prefs.baseUrl)
        val key = field("API key", prefs.apiKey, secret = true)
        val model = field("Model", prefs.model)
        col.addView(button("Use free Google Gemini") {
            url.setText("https://generativelanguage.googleapis.com/v1beta/openai")
            model.setText("gemini-flash-latest")
            toast("Now paste your Gemini key and tap Save")
        })
        col.addView(url); col.addView(key); col.addView(model)
        col.addView(CheckBox(this).apply {
            text = "Send screenshots to the cloud AI (lets it see icons and pictures; off = they stay on the phone)"
            isChecked = prefs.cloudScreenshots
            setOnCheckedChangeListener { _, on -> prefs.cloudScreenshots = on }
        })
        col.addView(button("Save settings") {
            prefs.baseUrl = url.text.toString()
            prefs.apiKey = key.text.toString()
            prefs.model = model.text.toString()
            toast("Saved")
        })

        // --- Log ---
        col.addView(heading("Log"))
        logView = TextView(this).apply {
            textSize = 13f
            setTextIsSelectable(true)
            typeface = Typeface.MONOSPACE
        }
        col.addView(logView)
        col.addView(button("Clear log") { LogBus.clear(); logLines.clear(); logView.text = "" })
        col.addView(button("Share debug log") {
            // Text only: commands, steps and the on-screen buttons Vajra saw (no screenshots).
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_SUBJECT, "Vajra debug log")
                .putExtra(android.content.Intent.EXTRA_TEXT, LogBus.all().joinToString("\n").takeLast(60000))
            startActivity(android.content.Intent.createChooser(send, "Share debug log"))
        })

        return ScrollView(this).apply {
            addView(col, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun runCommand(command: String) {
        val c = command.trim()
        when {
            c.isEmpty() -> toast("Type or speak a command first")
            !LocalModel.isDownloaded(this) && !prefs.isConfigured ->
                toast("Download the on-device model, or set up the server")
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
            else -> "Not downloaded. Vajra will use the server only."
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
                runOnUiThread { addLog("Model downloaded."); refreshModelStatus() }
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
