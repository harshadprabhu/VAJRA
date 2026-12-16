package com.vajra.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * The floating assistant: a Vajra bubble that stays on top of every app,
 * and a compact panel that slides up when you tap it (like Bixby or Gemini).
 * Runs inside the accessibility service, so it needs no extra permission.
 * All methods must be called on the main thread.
 */
class Overlay(private val service: VajraService) {

    private enum class Mode { HIDDEN, INPUT, RUNNING, CONFIRM, RESULT }

    companion object {
        /** Work shorter than this never shows the panel. */
        private const val SLOW_MS = 1500L
    }

    private val wm = service.getSystemService(WindowManager::class.java)
    private val dp = service.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private var bubble: ImageView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var panel: LinearLayout? = null
    private var panelLp: WindowManager.LayoutParams? = null

    private lateinit var status: TextView
    private lateinit var inputRow: LinearLayout
    private lateinit var input: EditText
    private lateinit var micBtn: Button
    private lateinit var confirmRow: LinearLayout
    private lateinit var allowBtn: Button
    private lateinit var denyBtn: Button
    private lateinit var confirmEdit: EditText
    private var confirmEditable = false
    private lateinit var stopBtn: Button

    private var mode = Mode.HIDDEN
    private var recognizer: SpeechRecognizer? = null
    var onAnswer: ((Boolean) -> Unit)? = null
    @Volatile
    var lastConfirmedText: String? = null

    // ---------------- bubble ----------------

    fun showBubble() {
        if (bubble != null) return
        val size = px(56)
        val view = ImageView(service).apply {
            setImageResource(R.drawable.vajra_bubble)
            elevation = px(6).toFloat()
            contentDescription = "Vajra"
            setPadding(px(4), px(4), px(4), px(4))
        }
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = service.resources.displayMetrics.widthPixels - size - px(8)
            y = service.resources.displayMetrics.heightPixels / 3
        }
        view.setOnTouchListener(BubbleDrag(lp, view))
        wm.addView(view, lp)
        bubble = view
        bubbleLp = lp
        paintBubble()
    }

    /** Red ring = muted, blue ring = listening (brighter while you speak). */
    /** Bubble ring: red = muted, blue = listening, amber = working, green = done. */
    private var working = false
    private var flashDone = false

    private fun paintBubble(hearing: Boolean = false) {
        val b = bubble ?: return
        val color = when {
            flashDone -> Color.rgb(76, 175, 80)
            working -> Color.rgb(255, 183, 77)
            !listening -> Color.rgb(229, 57, 53)
            hearing -> Color.rgb(120, 210, 255)
            else -> service.getColor(R.color.vajra_accent)
        }
        b.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.rgb(20, 24, 28))
            setStroke(px(if (hearing || working || flashDone) 4 else 3), color)
        }
        b.alpha = if (listening || working || flashDone) 1f else 0.85f
    }

    fun hideBubble() {
        bubble?.let { wm.removeView(it) }
        bubble = null
    }

    fun destroy() {
        if (listening) setListening(false)
        recognizer?.destroy(); recognizer = null
        hidePanel()
        hideBubble()
    }

    /** Drag the bubble anywhere; a short tap opens or closes the panel. */
    private inner class BubbleDrag(
        private val lp: WindowManager.LayoutParams, private val view: View,
    ) : View.OnTouchListener {
        private var startX = 0; private var startY = 0
        private var touchX = 0f; private var touchY = 0f
        private var moved = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    touchX = e.rawX; touchY = e.rawY; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX; val dy = e.rawY - touchY
                    if (abs(dx) > px(6) || abs(dy) > px(6)) moved = true
                    lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                    wm.updateViewLayout(view, lp)
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        // Snap to the nearest side of the screen.
                        val w = service.resources.displayMetrics.widthPixels
                        lp.x = if (lp.x + view.width / 2 < w / 2) px(8) else w - view.width - px(8)
                        wm.updateViewLayout(view, lp)
                    } else onBubbleTap()
                }
            }
            return true
        }
    }

    private var lastTap = 0L
    private val singleTap = Runnable { toggleListening() }

    private fun onBubbleTap() {
        val b = bubble ?: return
        val now = System.currentTimeMillis()
        if (now - lastTap < 300) {
            // Double tap: type a command.
            b.removeCallbacks(singleTap)
            lastTap = 0
            when (mode) {
                Mode.INPUT -> hidePanel()
                Mode.RUNNING, Mode.CONFIRM -> Unit
                else -> showInput()
            }
        } else {
            lastTap = now
            b.postDelayed(singleTap, 300)
        }
    }

    // ---------------- panel ----------------

    private fun buildPanel(): LinearLayout {
        val bg = GradientDrawable().apply {
            setColor(service.getColor(R.color.vajra_panel))
            cornerRadius = px(20).toFloat()
        }
        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding(px(16), px(14), px(16), px(14))
            elevation = px(10).toFloat()
        }

        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(ImageView(service).apply {
            setImageResource(R.drawable.vajra_bubble)
        }, LinearLayout.LayoutParams(px(28), px(28)))
        status = TextView(service).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(px(10), 0, px(6), 0)
            text = "What should I do?"
        }
        header.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(ImageButton(service).apply {
            setImageResource(android.R.drawable.ic_menu_manage)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Settings"
            setOnClickListener { openApp() }
        }, LinearLayout.LayoutParams(px(40), px(40)))
        header.addView(ImageButton(service).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Close"
            setOnClickListener { hidePanel() }
        }, LinearLayout.LayoutParams(px(40), px(40)))
        root.addView(header)

        // Command box + mic + go
        inputRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(8), 0, 0)
        }
        input = EditText(service).apply {
            hint = "Type a command..."
            setHintTextColor(Color.argb(150, 255, 255, 255))
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 3
            imeOptions = EditorInfo.IME_ACTION_GO
            setSingleLine(false)
            setOnEditorActionListener { _, id, _ ->
                if (id == EditorInfo.IME_ACTION_GO) { submit(); true } else false
            }
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        micBtn = Button(service).apply { text = "🎤"; setOnClickListener { listen() } }
        inputRow.addView(micBtn, LinearLayout.LayoutParams(px(56), LinearLayout.LayoutParams.WRAP_CONTENT))
        inputRow.addView(Button(service).apply { text = "Go"; setOnClickListener { submit() } },
            LinearLayout.LayoutParams(px(64), LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(inputRow)

        // Editable text for messages, shown above Allow / Deny
        confirmEdit = EditText(service).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 5
            visibility = View.GONE
        }
        root.addView(confirmEdit)

        // Allow / Deny for risky steps
        confirmRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(8), 0, 0)
        }
        allowBtn = Button(service).apply { text = "Allow"; setOnClickListener { answer(true) } }
        denyBtn = Button(service).apply { text = "Deny"; setOnClickListener { answer(false) } }
        confirmRow.addView(allowBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        confirmRow.addView(denyBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(confirmRow)

        stopBtn = Button(service).apply {
            text = "Stop"
            setOnClickListener { Agent.get(service).stop() }
        }
        root.addView(stopBtn)
        return root
    }

    private fun ensurePanel() {
        if (panel != null) return
        val view = buildPanel()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            y = px(12)
            horizontalMargin = 0.03f
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        wm.addView(view, lp)
        panel = view
        panelLp = lp
    }

    private fun setMode(m: Mode) {
        mode = m
        ensurePanel()
        inputRow.visibility = if (m == Mode.INPUT) View.VISIBLE else View.GONE
        confirmRow.visibility = if (m == Mode.CONFIRM) View.VISIBLE else View.GONE
        stopBtn.visibility = if (m == Mode.RUNNING || m == Mode.CONFIRM) View.VISIBLE else View.GONE

        // Only the input mode takes keyboard focus; otherwise the app underneath
        // stays the active window so Vajra can read and control it.
        val lp = panelLp ?: return
        confirmEdit.visibility = if (m == Mode.CONFIRM && confirmEditable) View.VISIBLE else View.GONE
        val typing = m == Mode.INPUT || (m == Mode.CONFIRM && confirmEditable)
        lp.flags = if (typing) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        panel?.let { wm.updateViewLayout(it, lp) }
        if (!typing) hideKeyboard()
    }

    fun showInput() {
        setMode(Mode.INPUT)
        status.text = "What should I do?"
        input.requestFocus()
        input.postDelayed({
            service.getSystemService(InputMethodManager::class.java)
                ?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    fun hidePanel() {
        hideKeyboard()
        panel?.let { wm.removeView(it) }
        panel = null
        panelLp = null
        mode = Mode.HIDDEN
    }

    private fun hideKeyboard() {
        panel?.let {
            service.getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(it.windowToken, 0)
        }
    }

    private fun submit() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        Agent.get(service).start(text, goHome = false)
    }

    private fun openApp() {
        hidePanel()
        service.startActivity(
            Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    // ---------------- called by the agent ----------------

    // Quick actions stay quiet: only the bubble glows. The panel appears only for
    // confirmations, questions, or work that takes longer than a moment.
    private var runStart = 0L
    private var pendingStatus = ""
    private val showSlow = Runnable {
        if (working && mode != Mode.RUNNING && mode != Mode.CONFIRM) {
            setMode(Mode.RUNNING); status.text = pendingStatus
        }
    }

    fun begin() {
        runStart = System.currentTimeMillis()
        working = true; flashDone = false
        paintBubble()
        if (mode == Mode.INPUT || mode == Mode.RESULT) hidePanel()
        (bubble ?: panel)?.postDelayed(showSlow, SLOW_MS)
    }

    fun running(text: String) {
        pendingStatus = text
        if (mode == Mode.RUNNING || mode == Mode.CONFIRM) {
            if (mode == Mode.RUNNING) status.text = text
            return
        }
        if (System.currentTimeMillis() - runStart >= SLOW_MS) { setMode(Mode.RUNNING); status.text = text }
    }

    fun confirm(question: String) {
        confirmEditable = false
        setMode(Mode.CONFIRM)
        status.text = "Allow this?\n$question"
        allowBtn.text = "Allow"
    }

    /** Shows editable text (e.g. a message) with Send / Cancel. */
    fun confirmText(question: String, text: String) {
        confirmEditable = true
        setMode(Mode.CONFIRM)
        status.text = "$question\n(edit if you like)"
        confirmEdit.setText(text)
        confirmEdit.setSelection(text.length)
        allowBtn.text = "Send"
    }

    /** The text as edited by the user. */
    fun confirmedText(): String = confirmEdit.text.toString().trim()

    private fun answer(ok: Boolean) {
        lastConfirmedText = if (confirmEditable) confirmedText() else null
        confirmEditable = false
        setMode(Mode.RUNNING)
        onAnswer?.invoke(ok)
        onAnswer = null
    }

    fun result(text: String) {
        working = false
        (bubble ?: panel)?.removeCallbacks(showSlow)
        val failed = Regex("^(?:Couldn't|I couldn't|Could not|I can't|Can't|Error|Not found)").containsMatchIn(text)
        val needsReading = !failed && text.isNotBlank() && (text.startsWith("Question") || text.startsWith("Allow") ||
            text.startsWith("Download") || text.startsWith("I need") || !Agent.isAck(text))
        if (!needsReading && !failed) {
            // Successful action: no text, no voice. Just a quick green flash on the bubble.
            hidePanel()
            flashDone = true; paintBubble()
            bubble?.postDelayed({ flashDone = false; paintBubble() }, 900)
            return
        }
        setMode(Mode.RESULT)
        status.text = text
        paintBubble()
        panel?.postDelayed({ if (mode == Mode.RESULT) hidePanel() }, if (failed) 3000 else 8000)
    }

    // ---------------- always-on listening ----------------

    var listening = false
        private set
    private var loopRecognizer: SpeechRecognizer? = null
    private val restart = Runnable { listenLoop() }

    fun toggleListening() = setListening(!listening)

    fun setListening(on: Boolean) {
        if (on && service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            LogBus.log("Microphone not allowed yet: open Vajra and allow it.")
            openApp()
            return
        }
        if (on && !SpeechRecognizer.isRecognitionAvailable(service)) {
            LogBus.log("No speech recogniser on this phone.")
            return
        }
        listening = on
        paintBubble()
        if (on) {
            ListenService.start(service)
            LogBus.log("Listening on. Tap the bubble to mute.")
            listenLoop()
        } else {
            bubble?.removeCallbacks(restart)
            loopRecognizer?.cancel()
            loopRecognizer?.destroy()
            loopRecognizer = null
            ListenService.stop(service)
            LogBus.log("Muted.")
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        val b = bubble ?: return
        b.removeCallbacks(restart)
        if (listening) b.postDelayed(restart, delayMs)
    }

    private fun listenLoop() {
        if (!listening) return
        val r = loopRecognizer ?: SpeechRecognizer.createSpeechRecognizer(service).also { loopRecognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() { paintBubble(hearing = true) }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { paintBubble() }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                paintBubble()
                if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                    error == SpeechRecognizer.ERROR_CLIENT
                ) {
                    loopRecognizer?.destroy(); loopRecognizer = null
                    scheduleRestart(800)
                } else scheduleRestart(250)
            }
            override fun onResults(results: Bundle?) {
                paintBubble()
                val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (said.isNotEmpty()) heard(said)
                scheduleRestart(250)
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            // Act soon after you stop talking.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 500L)
        }
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            scheduleRestart(1000)
        }
    }

    /** Pause the microphone while Vajra is talking, so it doesn't hear itself. */
    fun onSpeaking(on: Boolean) {
        if (!listening) return
        if (on) {
            bubble?.removeCallbacks(restart)
            loopRecognizer?.cancel()
        } else scheduleRestart(400)
    }

    /** Something was said while listening. */
    private fun heard(raw: String) {
        val agent = Agent.get(service)
        val lower = raw.lowercase().trim()
        if (Speaker.speaking || System.currentTimeMillis() - Speaker.lastSpokeAt < 700) return
        // Hands-free answers to "Allow this?" / "Send?"
        if (mode == Mode.CONFIRM) {
            when {
                Regex("^(?:yes|yeah|yep|yup|ok|okay|sure|go ahead|do it|send|send it|allow|confirm|haan|ha|haa|theek hai|kar do|bhej do)\\b").containsMatchIn(lower) -> answer(true)
                Regex("^(?:no|nope|nah|cancel|don't|do not|deny|stop|nahi|mat|ruk|ruko)\\b").containsMatchIn(lower) -> answer(false)
            }
            return
        }
        if (Regex("^(?:stop talking|shut up|quiet|be quiet|chup)").containsMatchIn(lower)) { Speaker.stop(); return }
        if (agent.running) {
            if (Regex("\\b(stop|cancel|abort|wait|enough)\\b").containsMatchIn(lower)) agent.stop()
            return // ignore other speech while a command is running
        }
        var command = raw
        // While taking notes or drawing, everything you say is for that: no "Vajra" needed.
        if (Prefs(service).wakeWord && Sessions.active == null) {
            val m = Regex("^(?:hey |ok |okay )?(?:vajra|vajr|bajra|wajra|vadra)[,.!]?\\s*(.*)$",
                RegexOption.IGNORE_CASE).matchEntire(raw.trim()) ?: return
            command = m.groupValues[1]
            if (command.isBlank()) return
        }
        LogBus.log("Heard: $command")
        agent.start(command, goHome = false)
    }

    // ---------------- voice (one-off, from the panel's mic button) ----------------

    private fun listen() {
        if (listening) {
            status.text = "Already listening: just say the command."
            return
        }
        if (service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            status.text = "Allow the microphone in the Vajra app first."
            openApp()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(service)) {
            status.text = "No speech recogniser on this phone."
            return
        }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(service).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { status.text = "Listening..." }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { status.text = "Got it..." }
            override fun onError(error: Int) { status.text = "Didn't catch that. Try again." }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.let { input.setText(it) }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onResults(results: Bundle?) {
                val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!said.isNullOrBlank()) {
                    input.setText(said)
                    submit()
                } else status.text = "Didn't catch that. Try again."
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        r.startListening(intent)
    }
}
