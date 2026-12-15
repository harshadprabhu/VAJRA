package com.vajra.agent

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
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
    private val logLines = ArrayDeque<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        agent = Agent(prefs) { line -> runOnUiThread { addLog(line) } }
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        val on = VajraService.instance != null
        serviceStatus.text = if (on) "Accessibility service: ON" else
            "Accessibility service: OFF (tap the button below to turn it on)"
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

        // --- Setup ---
        col.addView(heading("Setup"))
        serviceStatus = TextView(this)
        col.addView(serviceStatus)
        col.addView(button("Open accessibility settings") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        val url = field("Server URL (ends in /v1)", prefs.baseUrl)
        val key = field("API key", prefs.apiKey, secret = true)
        val model = field("Model", prefs.model)
        col.addView(url); col.addView(key); col.addView(model)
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
        col.addView(button("Clear log") { logLines.clear(); logView.text = "" })

        return ScrollView(this).apply {
            addView(col, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun runCommand(command: String) {
        val c = command.trim()
        when {
            c.isEmpty() -> toast("Type or speak a command first")
            !prefs.isConfigured -> toast("Fill in the server URL and API key, then Save")
            VajraService.instance == null -> toast("Turn on the Vajra accessibility service first")
            else -> agent.start(c)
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

    private fun addLog(line: String) {
        logLines.addLast(line)
        while (logLines.size > 200) logLines.removeFirst()
        logView.text = logLines.joinToString("\n")
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    companion object {
        private const val VOICE_REQUEST = 42
    }
}
