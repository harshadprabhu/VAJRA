package com.vajra.agent

import android.Manifest
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * The floating assistant, kept minimal: just the Vajra bubble.
 *  - Ring: red = muted, blue = listening (brighter while you speak),
 *    spinning dots = working, green = done, red flash = something went wrong.
 *  - A small note appears BESIDE the bubble only when there's something to read
 *    (an answer, a problem, a question). No panel at the bottom of the screen.
 *  - Tap: mute / listen (while working: stop). Double-tap: type a command. Long-press: Vajra settings.
 * Runs inside the accessibility service, so it needs no extra permission.
 * All methods must be called on the main thread.
 */
class Overlay(private val service: VajraService) {

    private enum class Mode { HIDDEN, INPUT, RUNNING, CONFIRM, RESULT }

    private val wm = service.getSystemService(WindowManager::class.java)
    private val dp = service.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private var bubble: BubbleView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var tip: LinearLayout? = null
    private var tipLp: WindowManager.LayoutParams? = null
    private var tipInput: EditText? = null

    private var mode = Mode.HIDDEN
    private var recognizer: SpeechRecognizer? = null
    var onAnswer: ((Boolean) -> Unit)? = null
    @Volatile
    var lastConfirmedText: String? = null
    private var confirmEditable = false

    // ---------------- the bubble ----------------

    private enum class Ring { MUTED, LISTENING, HEARING, WORKING, DONE, ERROR }

    /** The logo in a dark circle with a coloured ring; the ring spins as dots while working. */
    private inner class BubbleView : View(service) {
        var ring = Ring.MUTED
            set(v) { field = v; animateIfNeeded(); invalidate() }
        private val logo = service.getDrawable(R.drawable.vajra_bubble)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 24, 28) }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private var angle = 0f
        private var spinner: ValueAnimator? = null
        private val box = RectF()

        private fun animateIfNeeded() {
            if (ring == Ring.WORKING || ring == Ring.HEARING) {
                if (spinner == null) spinner = ValueAnimator.ofFloat(0f, 360f).apply {
                    duration = 1100; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                    addUpdateListener { angle = it.animatedValue as Float; invalidate() }
                    start()
                }
            } else { spinner?.cancel(); spinner = null; angle = 0f }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val ringW = px(3).toFloat()
            val r = minOf(w, h) / 2f - ringW
            canvas.drawCircle(w / 2, h / 2, r, fill)
            val inset = (r * 0.32f).toInt()
            logo?.setBounds(inset + ringW.toInt(), inset + ringW.toInt(), (w - inset - ringW).toInt(), (h - inset - ringW).toInt())
            logo?.draw(canvas)
            box.set(ringW, ringW, w - ringW, h - ringW)
            stroke.strokeWidth = ringW
            stroke.pathEffect = null
            when (ring) {
                Ring.WORKING -> {
                    // Spinning dots, like a loading hourglass.
                    stroke.color = service.getColor(R.color.vajra_accent)
                    stroke.strokeWidth = ringW * 1.3f
                    val c = (Math.PI * box.width()).toFloat()
                    stroke.pathEffect = DashPathEffect(floatArrayOf(c / 40f, c / 24f), 0f)
                    canvas.save(); canvas.rotate(angle, w / 2, h / 2)
                    canvas.drawArc(box, 0f, 360f, false, stroke)
                    canvas.restore()
                }
                Ring.HEARING -> {
                    stroke.color = Color.rgb(120, 210, 255)
                    stroke.strokeWidth = ringW * (1.2f + 0.3f * kotlin.math.sin(Math.toRadians(angle * 2.0)).toFloat())
                    canvas.drawArc(box, 0f, 360f, false, stroke)
                }
                else -> {
                    stroke.color = when (ring) {
                        Ring.MUTED -> Color.rgb(229, 57, 53)
                        Ring.LISTENING -> service.getColor(R.color.vajra_accent)
                        Ring.DONE -> Color.rgb(67, 200, 90)
                        Ring.ERROR -> Color.rgb(244, 67, 54)
                        else -> Color.GRAY
                    }
                    if (ring == Ring.DONE || ring == Ring.ERROR) stroke.strokeWidth = ringW * 1.4f
                    canvas.drawArc(box, 0f, 360f, false, stroke)
                }
            }
        }

        override fun onDetachedFromWindow() { spinner?.cancel(); spinner = null; super.onDetachedFromWindow() }
    }

    fun showBubble() {
        if (bubble != null) return
        val size = px(58)
        val view = BubbleView().apply { contentDescription = "Vajra"; elevation = px(6).toFloat() }
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = service.resources.displayMetrics.widthPixels - size - px(8)
            y = service.resources.displayMetrics.heightPixels / 3
        }
        view.setOnTouchListener(BubbleTouch(lp, view))
        wm.addView(view, lp)
        bubble = view
        bubbleLp = lp
        paintBubble()
    }

    private var working = false
    private var flash: Ring? = null

    private fun paintBubble(hearing: Boolean = false) {
        val b = bubble ?: return
        b.ring = flash ?: when {
            working -> Ring.WORKING
            !listening -> Ring.MUTED
            hearing -> Ring.HEARING
            else -> Ring.LISTENING
        }
        b.alpha = if (listening || working || flash != null) 1f else 0.85f
    }

    private fun flashRing(r: Ring, ms: Long) {
        flash = r; paintBubble()
        bubble?.postDelayed({ if (flash == r) { flash = null; paintBubble() } }, ms)
    }

    fun hideBubble() {
        hideTip()
        bubble?.let { wm.removeView(it) }
        bubble = null
    }

    fun destroy() {
        if (listening) setListening(false)
        recognizer?.destroy(); recognizer = null
        hidePanel()
        hideBubble()
    }

    /** Drag anywhere; tap = mute/listen (or stop while working); double-tap = type; long-press = settings. */
    private inner class BubbleTouch(
        private val lp: WindowManager.LayoutParams, private val view: View,
    ) : View.OnTouchListener {
        private var startX = 0; private var startY = 0
        private var touchX = 0f; private var touchY = 0f
        private var moved = false
        private var longPressed = false
        private val longPress = Runnable { longPressed = true; openApp() }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    touchX = e.rawX; touchY = e.rawY; moved = false; longPressed = false
                    view.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong() + 150)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX; val dy = e.rawY - touchY
                    if (abs(dx) > px(6) || abs(dy) > px(6)) { moved = true; view.removeCallbacks(longPress) }
                    lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                    wm.updateViewLayout(view, lp)
                    placeTip()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(longPress)
                    if (moved) {
                        // Snap to the nearest side of the screen.
                        val w = service.resources.displayMetrics.widthPixels
                        lp.x = if (lp.x + view.width / 2 < w / 2) px(8) else w - view.width - px(8)
                        wm.updateViewLayout(view, lp)
                        placeTip()
                    } else if (!longPressed && e.action == MotionEvent.ACTION_UP) onBubbleTap()
                }
            }
            return true
        }
    }

    private var lastTap = 0L
    private val singleTap = Runnable {
        when {
            working && mode != Mode.CONFIRM -> { Agent.get(service).stop(); flashRing(Ring.ERROR, 600) }
            mode == Mode.RESULT -> hideTip()
            else -> toggleListening()
        }
    }

    private fun onBubbleTap() {
        val b = bubble ?: return
        val now = System.currentTimeMillis()
        if (now - lastTap < 300) {
            b.removeCallbacks(singleTap)
            lastTap = 0
            if (mode == Mode.INPUT) hideTip() else if (mode != Mode.CONFIRM) showInput()
        } else {
            lastTap = now
            b.postDelayed(singleTap, 300)
        }
    }

    // ---------------- the note beside the bubble ----------------

    /** Dark frosted glass: readable over any app, with the same lit edge as the app screen. */
    private fun pill(): android.graphics.drawable.Drawable = android.graphics.drawable.LayerDrawable(arrayOf(
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(228, 24, 32, 42), Color.argb(238, 12, 16, 22)))
            .apply { cornerRadius = px(20).toFloat() },
        GlassDrawable(px(20).toFloat(), service.resources.displayMetrics.density, fillTop = 0.06f, fillBottom = 0.0f),
    ))

    private fun roundButton(label: String, color: Int, onClick: () -> Unit) = TextView(service).apply {
        text = label
        textSize = 16f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        background = android.graphics.drawable.LayerDrawable(arrayOf(
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) },
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(90, 255, 255, 255), Color.TRANSPARENT))
                .apply { shape = GradientDrawable.OVAL; setStroke(px(1), Color.argb(70, 255, 255, 255)) },
        ))
        elevation = px(4).toFloat()
        setOnClickListener { onClick() }
    }

    /** Puts the note next to the bubble, on the side with room. */
    private fun placeTip() {
        val t = tip ?: return
        val lp = tipLp ?: return
        val b = bubbleLp ?: return
        val w = service.resources.displayMetrics.widthPixels
        val onRight = b.x + px(29) > w / 2
        lp.gravity = Gravity.TOP or (if (onRight) Gravity.END else Gravity.START)
        lp.x = if (onRight) w - b.x + px(6) else b.x + px(58) + px(6)
        lp.y = b.y + px(4)
        wm.updateViewLayout(t, lp)
    }

    private fun showTip(content: LinearLayout, focusable: Boolean) {
        hideTip()
        content.background = pill()
        content.setPadding(px(14), px(10), px(10), px(10))
        content.elevation = px(8).toFloat()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END }
        wm.addView(content, lp)
        tip = content
        tipLp = lp
        placeTip()
    }

    private fun hideTip() {
        hideKeyboard()
        tip?.let { wm.removeView(it) }
        tip = null; tipLp = null; tipInput = null
        if (mode != Mode.RUNNING) mode = Mode.HIDDEN
    }

    /** Kept for callers: hides whatever note is showing. */
    fun hidePanel() = hideTip()

    private fun tipText(text: String, color: Int = Color.WHITE, lines: Int = 4) = TextView(service).apply {
        this.text = text
        setTextColor(color)
        textSize = 14f
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        maxWidth = px(250)
    }

    /** A short note beside the bubble that fades by itself; tap it to close (or open the log if cut short). */
    private fun note(text: String, error: Boolean, ms: Long) {
        val row = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tv = tipText(text.removePrefix("Question: "), if (error) Color.rgb(255, 138, 128) else Color.WHITE)
        row.addView(tv)
        row.setOnClickListener { if (tv.layout?.getEllipsisCount((tv.lineCount - 1).coerceAtLeast(0)) ?: 0 > 0) openApp() else hideTip() }
        mode = Mode.RESULT
        showTip(row, focusable = false)
        val shown = tip
        row.postDelayed({ if (tip === shown && mode == Mode.RESULT) hideTip() }, ms)
    }

    // ---------------- typing a command (double-tap) ----------------

    fun showInput() {
        val row = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val et = EditText(service).apply {
            hint = "Tell Vajra…"
            setHintTextColor(Color.argb(140, 255, 255, 255))
            setTextColor(Color.WHITE)
            textSize = 15f
            background = null
            minWidth = px(180); maxWidth = px(230)
            imeOptions = EditorInfo.IME_ACTION_GO
            isSingleLine = true
            setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_GO) { submit(); true } else false }
        }
        row.addView(et)
        row.addView(roundButton("➤", service.getColor(R.color.vajra_accent)) { submit() }, LinearLayout.LayoutParams(px(34), px(34)))
        mode = Mode.INPUT
        showTip(row, focusable = true)
        tipInput = et
        et.requestFocus()
        et.postDelayed({ service.getSystemService(InputMethodManager::class.java)?.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT) }, 150)
    }

    private fun hideKeyboard() {
        tip?.let { service.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    private fun submit() {
        val text = tipInput?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        hideTip()
        Agent.get(service).start(text, goHome = false)
    }

    private fun openApp() {
        hideTip()
        service.startActivity(Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---------------- called by the agent ----------------

    fun begin() {
        working = true; flash = null
        if (mode == Mode.INPUT || mode == Mode.RESULT) hideTip()
        mode = Mode.RUNNING
        paintBubble()
    }

    /** Progress text isn't shown (the spinning ring says "working"); it goes to the log only. */
    fun running(text: String) {}

    /** "Allow this?": a small question beside the bubble with ✓ and ✕ (or say yes / no). */
    fun confirm(question: String) {
        confirmEditable = false
        val col = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tipText(question, lines = 5))
        col.addView(yesNo())
        mode = Mode.CONFIRM
        showTip(col, focusable = false)
    }

    /** Editable text (e.g. a message) with ✓ / ✕; only used when "Ask me before sending" is on. */
    fun confirmText(question: String, text: String) {
        confirmEditable = true
        val col = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tipText(question, Color.argb(190, 255, 255, 255), 2))
        val et = EditText(service).apply {
            setText(text); setSelection(text.length)
            setTextColor(Color.WHITE); textSize = 15f; maxLines = 5; maxWidth = px(250); minWidth = px(200)
        }
        col.addView(et)
        col.addView(yesNo())
        mode = Mode.CONFIRM
        showTip(col, focusable = true)
        tipInput = et
    }

    private fun yesNo() = LinearLayout(service).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, px(8), 0, 0)
        addView(roundButton("✕", Color.rgb(90, 40, 40)) { answer(false) }, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
        addView(roundButton("✓", Color.rgb(46, 125, 50)) { answer(true) }, LinearLayout.LayoutParams(px(36), px(36)))
    }

    /** The text as edited by the user. */
    fun confirmedText(): String = tipInput?.text?.toString()?.trim().orEmpty()

    private fun answer(ok: Boolean) {
        lastConfirmedText = if (confirmEditable) confirmedText() else null
        confirmEditable = false
        hideTip()
        mode = if (working) Mode.RUNNING else Mode.HIDDEN
        onAnswer?.invoke(ok)
        onAnswer = null
    }

    fun result(text: String) {
        working = false
        mode = Mode.HIDDEN
        val failed = Regex("^(?:Couldn't|I couldn't|Could not|I can't|Can't|Error|Not found|Stopped|I don't see|I lost|No )").containsMatchIn(text) ||
            text.contains("but I couldn't")
        val needsReading = !failed && text.isNotBlank() && (text.startsWith("Question") || text.startsWith("Allow") ||
            text.startsWith("Download") || text.startsWith("I need") || !Agent.isAck(text))
        when {
            failed -> { flashRing(Ring.ERROR, 1800); note(text, error = true, ms = 4000) }
            needsReading -> {
                flashRing(Ring.DONE, 900)
                // Longer answers stay longer; tap to close.
                note(text, error = false, ms = (3500L + text.length * 45L).coerceAtMost(12000L))
            }
            else -> { hideTip(); flashRing(Ring.DONE, 900) }
        }
    }

    // ---------------- always-on listening ----------------

    var listening = false
        private set
    private var loopRecognizer: SpeechRecognizer? = null
    private val voiceIn = VoiceIn(service)
    @Volatile private var injected = false
    private var onDeviceNow = false
    @Volatile private var listenStartedAt = 0L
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
        if (on && !liveOn() && !aiEarsOn() && !SpeechRecognizer.isRecognitionAvailable(service)) {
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
            ears?.stop(); ears = null
            live?.stop(); live = null
            loopRecognizer?.cancel()
            loopRecognizer?.destroy()
            loopRecognizer = null
            voiceIn.stop()
            ListenService.stop(service)
            LogBus.log("Muted.")
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        val b = bubble ?: return
        b.removeCallbacks(restart)
        if (listening) b.postDelayed(restart, delayMs)
    }

    // ---------------- AI ears ----------------

    private var ears: Ears? = null
    @Volatile private var earsFailures = 0

    /** AI ears when switched on and an AI that can listen (Groq, Mistral, Gemini) is connected. */
    private fun aiEarsOn(): Boolean {
        val prefs = Prefs(service)
        return prefs.aiEars && earsFailures < 3 && Stt.providers(prefs).isNotEmpty()
    }

    private fun startEars() {
        if (ears?.running == true) return
        loopRecognizer?.cancel(); loopRecognizer?.destroy(); loopRecognizer = null
        ears = Ears(service,
            onStart = { bubble?.post {
                paintBubble(hearing = true); speechStartAt = System.currentTimeMillis()
                readyApp = null; readyContact = null; readyUrl = null; aiAskedAt = 0; aiCalls = 0; lastPartial = ""
            } },
            onPartial = { p -> bubble?.post {
                if (p == lastPartial) return@post
                lastPartial = p
                bubble?.removeCallbacks(earlyRun)
                bubble?.postDelayed(earlyRun, 150)
                getReady(p)
            } },
            onFinal = { text, ms, who, snr -> bubble?.post {
                paintBubble(); bubble?.removeCallbacks(earlyRun)
                earsFailures = 0
                if (text.isBlank()) return@post
                LogBus.log("Speech ($who): \"$text\" ready $ms ms after you stopped, %.0f dB above the room".format(snr))
                finishHeard(text, snr)
            } },
            onFail = { why -> bubble?.post {
                paintBubble()
                earsFailures++
                LogBus.log("AI ears: $why")
                if (!aiEarsOn() && listening) {
                    LogBus.log("AI ears failed 3 times: using the phone's recogniser for now.")
                    ears?.stop(); ears = null; scheduleRestart(300)
                }
            } },
        ).also { it.start() }
        LogBus.log("Listening with AI ears (${Stt.providers(Prefs(service)).joinToString(", ") { Providers.info(it).name }}).")
    }

    /** The whole sentence is in: run it (or only the part not already started early). */
    private fun finishHeard(said: String, snrDb: Double = 99.0) {
        val early = startedEarly
        startedEarly = null; lastPartial = ""
        if (said.isEmpty()) return
        val full = Lang.normalise(said)
        val rest = early?.let { e -> Regex("^${Regex.escape(e)}\\s+(?:and then|and|then)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(full)?.groupValues?.get(1) }
        when {
            early == null -> heard(said, snrDb)
            full.equals(early, true) -> {}
            rest != null -> heard(rest, snrDb)
            else -> heard(said, snrDb)
        }
    }

    // ---------------- Vajra Live ----------------

    private var live: LiveSession? = null
    @Volatile private var liveFailures = 0

    /** Live when switched on and a Gemini key is connected; after two failures, the normal path for now. */
    private fun liveOn(): Boolean {
        val prefs = Prefs(service)
        return prefs.liveMode && liveFailures < 2 && prefs.mode != Prefs.MODE_LOCAL_ONLY && prefs.readyFor(Providers.GEMINI)
    }

    private fun startLive() {
        if (live?.running == true) return
        loopRecognizer?.cancel(); loopRecognizer?.destroy(); loopRecognizer = null
        ears?.stop(); ears = null
        live = LiveSession(service) { why ->
            bubble?.post {
                liveFailures++
                live = null
                LogBus.log("Vajra Live stopped ($why); using the normal path.")
                if (listening) scheduleRestart(500)
            }
        }.also { it.start() }
        paintBubble(hearing = true)
    }

    private fun listenLoop() {
        if (!listening) return
        if (liveOn()) { startLive(); return }
        if (aiEarsOn()) { startEars(); return }
        if (loopRecognizer != null && onDeviceNow != VoiceIn.useOnDevice) { loopRecognizer?.destroy(); loopRecognizer = null }
        val r = loopRecognizer ?: (if (VoiceIn.useOnDevice && android.os.Build.VERSION.SDK_INT >= 31)
            SpeechRecognizer.createOnDeviceSpeechRecognizer(service) else SpeechRecognizer.createSpeechRecognizer(service))
            .also { loopRecognizer = it; onDeviceNow = VoiceIn.useOnDevice }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { readyApp = null; readyContact = null; readyUrl = null; aiAskedAt = 0; aiCalls = 0 }
            override fun onBeginningOfSpeech() { paintBubble(hearing = true); speechStartAt = System.currentTimeMillis() }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { paintBubble(); speechEndAt = System.currentTimeMillis(); if (injected) voiceIn.stop() }
            override fun onPartialResults(partialResults: Bundle?) {
                // Start simple commands before you've finished the sentence (like a person would).
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (p.isEmpty() || p == lastPartial) return
                lastPartial = p
                bubble?.removeCallbacks(earlyRun)
                bubble?.postDelayed(earlyRun, 300)
                getReady(p)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                bubble?.removeCallbacks(earlyRun)
                paintBubble()
                if (injected) {
                    voiceIn.stop()
                    val quick = System.currentTimeMillis() - listenStartedAt < 1500
                    if (quick && error in setOf(SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_AUDIO, 13 /* language/source unsupported */)) VoiceIn.refused()
                    // You spoke (Vajra's copy has speech) but the recogniser heard nothing: it isn't taking
                    // Vajra's audio. Stop handing it over at once, so the next try uses the microphone directly.
                    if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) && voiceIn.lastSpeech() != null) {
                        VoiceIn.supported = false
                        LogBus.log("Voice: the recogniser wasn't hearing Vajra's audio; using the microphone directly.")
                    }
                    // Nothing recognised but you did speak: the on-phone model gets a listen.
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        val wav = voiceIn.lastSpeech()
                        if (wav != null && LocalModel.isLoaded && LocalModel.hasAudio) decideThenAct(emptyList(), wav)
                    }
                }
                if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                    error == SpeechRecognizer.ERROR_CLIENT
                ) {
                    loopRecognizer?.destroy(); loopRecognizer = null
                    scheduleRestart(600)
                } else scheduleRestart(120)
            }
            override fun onResults(results: Bundle?) {
                paintBubble()
                bubble?.removeCallbacks(earlyRun)
                val all = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val conf = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                val heardList = all.mapIndexed { i, t -> SpeechPick.Heard(t, conf?.getOrNull(i) ?: -1f) }
                val wav = if (injected) voiceIn.lastSpeech().also { voiceIn.stop(); VoiceIn.accepted() } else null
                val said = all.firstOrNull()?.trim().orEmpty()
                // Several guesses, or a doubt worth a second listen: decide off the main thread, then act.
                if (startedEarly == null && mode != Mode.CONFIRM && Sessions.active == null && said.isNotEmpty() &&
                    (heardList.size > 1 || (conf?.firstOrNull() ?: 1f) < 0.6f)) {
                    lastPartial = ""
                    logSpeechTiming(said)
                    decideThenAct(heardList, wav)
                    scheduleRestart(120)
                    return
                }
                val early = startedEarly
                startedEarly = null; lastPartial = ""
                if (said.isNotEmpty()) {
                    logSpeechTiming(said, early != null)
                    val full = Lang.normalise(said)
                    val rest = early?.let { e -> Regex("^${Regex.escape(e)}\\s+(?:and then|and|then)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(full)?.groupValues?.get(1) }
                    when {
                        early == null -> heard(said)
                        full.equals(early, true) -> {} // already done while you were speaking
                        rest != null -> heard(rest)    // "open whatsapp ... and message andy": first part already ran
                        else -> heard(said)
                    }
                }
                scheduleRestart(120)
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            // The online recogniser is far more accurate (Indian English, names, Hinglish); it falls back to
            // the offline one by itself when there's no network.
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5) // several guesses, so Vajra can pick the right one
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS,
                    ArrayList(VoiceIn.names(service, service.apps).take(100)))
            }
            // Act soon after you stop talking.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 450L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 350L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 300L)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        injected = voiceIn.attach(intent) // Vajra keeps a copy of what you say (for a second listen)
        listenStartedAt = System.currentTimeMillis()
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            voiceIn.stop()
            scheduleRestart(1000)
        }
    }

    /** Speed log: how long the phone's recogniser took after you stopped talking. */
    private fun logSpeechTiming(said: String, early: Boolean = false) {
        val now = System.currentTimeMillis()
        if (speechEndAt > 0) LogBus.log("Speech: \"$said\" ready ${now - speechEndAt} ms after you stopped" +
            (if (speechStartAt > 0) " (you spoke for ${speechEndAt - speechStartAt} ms)" else "") +
            (if (early) ", already started early" else "") + (if (injected) "" else " [recogniser's own mic]"))
        speechEndAt = 0; speechStartAt = 0
    }

    /** Weigh what was heard (and maybe let Gemma listen again), then act on it. */
    private fun decideThenAct(heardList: List<SpeechPick.Heard>, wav: ByteArray?) {
        Thread {
            val text = try { Hearing.decide(service, heardList, wav) } catch (e: Exception) { heardList.firstOrNull()?.text }
            bubble?.post {
                if (text.isNullOrBlank()) note("Okay — say it again.", error = false, ms = 2500)
                else heard(text)
            }
        }.start()
    }

    /** Tests on the emulator (no microphone): hear this recording as if it were spoken now. */
    fun hearRecording(pcm: ByteArray) {
        voiceIn.useRecording(pcm)
        if (!listening) setListening(true)
        else { bubble?.removeCallbacks(restart); loopRecognizer?.cancel(); listenLoop() }
    }

    /** Tests: act as if the recogniser returned these guesses. */
    fun hearGuesses(list: List<SpeechPick.Heard>) = decideThenAct(list, null)

    private var lastPartial = ""
    @Volatile private var speechStartAt = 0L
    @Volatile private var speechEndAt = 0L
    @Volatile private var startedEarly: String? = null

    /**
     * Words heard so far haven't changed for a moment and are a complete, harmless instant command
     * ("open whatsapp", "torch on", "volume up"): do it now, before the recogniser finishes.
     * Anything that sends, pays, calls, needs the AI, or might continue ("open whatsapp and ...") waits.
     */
    private val earlyRun = Runnable {
        val p = Lang.normalise(lastPartial)
        if (p.isBlank() || startedEarly != null || mode == Mode.CONFIRM || Sessions.active != null || mediaPlaying()) return@Runnable
        if (Prefs(service).wakeWord || Agent.get(service).running) return@Runnable
        if (Intents.clauses(p).size > 1 || Regex("\\b(?:and|then|to|with|on|in|for|the|a|my)$", RegexOption.IGNORE_CASE).containsMatchIn(p)) return@Runnable
        val intent = Intents.parse(p)
        // "open" only for well-known app names, so a half-heard "open you..." doesn't open the wrong app.
        // Never open an app on half-heard words ("open you..." isn't "open YouTube" yet): only harmless ones.
        val safe = intent?.optString("type") in setOf("home", "back", "scroll", "recents") ||
            Rules.everyday(p)?.kind in setOf("torch", "volume_up", "volume_down", "volume_set", "volume_max", "mute", "unmute",
                "media_key", "setting", "brightness", "time", "date", "battery")
        if (!safe) return@Runnable
        startedEarly = p
        LogBus.log("Started early (still listening, ${if (speechStartAt > 0) System.currentTimeMillis() - speechStartAt else 0} ms after you began): $p")
        Agent.get(service).start(p, goHome = false)
    }

    // ---------------- getting ready while you talk ----------------

    @Volatile private var readyApp: String? = null
    @Volatile private var readyContact: String? = null
    private val readyWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var readyLatest = ""

    /**
     * While you're still talking, opens the app you named (and the person's chat) so it's ready when
     * you finish: "text on WhatsApp to Prajwal..." opens WhatsApp at once, then Prajwal's chat. Change
     * your mind ("no no, Telegram... no, just normal SMS") and it switches. Only opens things: nothing
     * is typed or sent until the whole sentence is in.
     */
    private fun getReady(partial: String) {
        if (mode == Mode.CONFIRM || Sessions.active != null || startedEarly != null || mediaPlaying()) return
        val agent = Agent.get(service)
        if (agent.running) return
        var heardNow = Lang.normalise(partial)
        if (Prefs(service).wakeWord) {
            heardNow = Regex("^(?:hey |ok |okay )?(?:vajra|vajr|bajra|wajra|vadra)[,.!]?\\s*(.*)$", RegexOption.IGNORE_CASE)
                .matchEntire(partial.trim())?.groupValues?.get(1) ?: return
        }
        readyLatest = heardNow
        readyWorker.execute {
            if (heardNow != readyLatest) return@execute // newer words already arrived
            val prep = PrepText.prep(heardNow)
            val app = prep.app ?: run { askAiToGetReady(heardNow); return@execute }
            // Maps, YouTube and the like: the app opens now, and the AI gets the route or search ready next.
            if (app !in PrepText.CHAT_APPS) askAiToGetReady(heardNow)
            try {
                if (app != readyApp) {
                    val found = service.apps.find(app) ?: return@execute
                    if (Agent.get(service).running) return@execute
                    service.apps.launch(found)
                    LogBus.log("Getting ready (still listening): opened ${found.label}" + (readyApp?.let { " instead of $it" } ?: ""))
                    readyApp = app; readyContact = null
                }
                val who = prep.contact ?: return@execute
                if (who == readyContact || app !in PrepText.CHAT_APPS) return@execute
                if (service.checkSelfPermission(Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return@execute
                val person = Contacts.findPhone(service, who) ?: return@execute
                // Only a clear match ("prajwal" -> "Prajwal Bakshi"), never a guess.
                val d = person.name.lowercase()
                if (!(d == who || d.startsWith("$who ") || d.startsWith(who) && who.contains(' ') || d.split(' ').firstOrNull() == who)) return@execute
                val number = person.phone ?: return@execute
                val intent = if (app == "WhatsApp")
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://api.whatsapp.com/send?phone=" +
                        (Contacts.whatsAppNumber(service, person.name) ?: Contacts.waNumber(number)))).setPackage("com.whatsapp")
                else Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:" + android.net.Uri.encode(number)))
                if (Agent.get(service).running) return@execute
                service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                readyContact = who
                LogBus.log("Getting ready (still listening): opened ${person.name}'s chat")
            } catch (e: Exception) {
                LogBus.log("Getting ready: ${e.message?.take(60)}")
            }
        }
    }

    @Volatile private var readyUrl: String? = null
    @Volatile private var aiAskedAt = 0
    @Volatile private var aiBusy = false
    @Volatile private var aiLastAt = 0L
    @Volatile private var aiCalls = 0
    private val aiReadyWorker = java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * Anything the rules don't know (any app, a route, a web page): the fastest connected AI names one safe
     * first step from the words so far, and Vajra takes it while you keep talking. Asked again as more
     * words come (every 2 new words), so a change of mind switches it. Text only; no screen is sent.
     */
    private fun askAiToGetReady(words: String) {
        val count = words.split(' ').count { it.isNotBlank() }
        if (count < 2 || count < aiAskedAt + 2 || aiBusy) return
        // At most one every 1.5 s and 4 per sentence: getting ready must never use up the AI's budget.
        val now = System.currentTimeMillis()
        if (now - aiLastAt < 1500 || aiCalls >= 4) return
        val prefs = Prefs(service)
        if (prefs.mode == Prefs.MODE_LOCAL_ONLY) return
        val conductor = Conductor(service, prefs)
        val app = service.currentPackage()
        // A spare AI (not the one that will do the main work), with budget to spare.
        val quick = conductor.spare(app) ?: return
        aiAskedAt = count; aiBusy = true; aiLastAt = now; aiCalls++
        Conductor.budget(quick).used(now)
        aiReadyWorker.execute {
            try {
                val t0 = System.currentTimeMillis()
                val reply = LlmClient(prefs).chat(PrepText.AI_PROMPT, "Words so far: $words\nApp on screen: ${service.currentAppLabel()}",
                    provider = quick, maxTokens = 60, fast = true)
                if (words != readyLatest && !readyLatest.startsWith(words)) return@execute // you've moved on
                if (Agent.get(service).running || startedEarly != null) return@execute
                val ms = System.currentTimeMillis() - t0
                when (val step = PrepText.parseAi(reply)) {
                    is PrepText.Step.Open -> {
                        val found = service.apps.find(step.app) ?: return@execute
                        if (found.label == readyApp) return@execute
                        service.apps.launch(found)
                        readyApp = found.label; readyContact = null; readyUrl = null
                        LogBus.log("Getting ready (still listening, ${Providers.info(quick).name} ${ms} ms): opened ${found.label}")
                    }
                    is PrepText.Step.Url -> {
                        if (step.url == readyUrl) return@execute
                        service.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(step.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        readyUrl = step.url; readyApp = null; readyContact = null
                        LogBus.log("Getting ready (still listening, ${Providers.info(quick).name} ${ms} ms): ${step.url.take(90)}")
                    }
                    PrepText.Step.None -> {}
                }
            } catch (e: Exception) {
                // Getting ready is a bonus: a busy AI just means the full sentence does all the work.
                if (e is LlmClient.AiError && e.code == 429) Conductor.budget(quick).tooMany(System.currentTimeMillis())
            } finally { aiBusy = false }
        }
    }

    /** Pause the microphone while Vajra is talking, so it doesn't hear itself. */
    fun onSpeaking(on: Boolean) {
        if (!listening) return
        ears?.let { if (it.running) { it.pause(on); return } }
        if (on) {
            bubble?.removeCallbacks(restart)
            loopRecognizer?.cancel()
        } else scheduleRestart(400)
    }

    private fun mediaPlaying(): Boolean = try {
        service.getSystemService(android.media.AudioManager::class.java)?.isMusicActive == true
    } catch (_: Exception) { false }

    /**
     * Something was said near the phone. Was it said TO Vajra? While a video or music plays, its dialogue
     * reaches the mic too, so: "Vajra ..." always counts; a known command spoken close to the phone counts;
     * far-away or long speech is ignored; anything else a quick AI judges (command, or dialogue?).
     */
    private fun heard(raw: String, snrDb: Double = 99.0) {
        if (Speaker.speaking || System.currentTimeMillis() - Speaker.lastSpokeAt < 700) return
        val media = mediaPlaying()
        if (!media) { heardDirected(raw); return }
        val t = raw.trim()
        val wake = Regex("^(?:hey |ok |okay )?(?:vajra|vajr|bajra|wajra|vadra)\\b", RegexOption.IGNORE_CASE).containsMatchIn(t)
        val n = Lang.normalise(t)
        val known = mode == Mode.CONFIRM ||
            Regex("^(?:stop|pause|play|resume|cancel|next|previous|mute|volume)\\b", RegexOption.IGNORE_CASE).containsMatchIn(n) ||
            Router.plan(n, Ctx(onHome = service.isOnHome(), app = service.currentAppLabel())).let { p -> p.isNotEmpty() && p.none { it.startsWith("model") } }
        when (EarsText.directed(t, media, wake, known, snrDb)) {
            EarsText.Verdict.ACCEPT -> heardDirected(raw)
            EarsText.Verdict.IGNORE -> LogBus.log("Ignored (sounded like the video, not you): ${t.take(60)}")
            EarsText.Verdict.ASK_AI -> {
                val prefs = Prefs(service)
                val judge = Conductor(service, prefs).spare(service.currentPackage())
                if (judge == null) { LogBus.log("Ignored while media plays (say \"Vajra\" first): ${t.take(60)}"); return }
                Thread {
                    val ok = try {
                        LlmClient(prefs).chat(EarsText.DIRECTED_PROMPT, t, provider = judge, maxTokens = 4, fast = true).uppercase().contains("COMMAND")
                    } catch (_: Exception) { false }
                    bubble?.post {
                        if (ok) heardDirected(raw) else LogBus.log("Ignored (${Providers.info(judge).name}: not said to Vajra): ${t.take(60)}")
                    }
                }.start()
            }
        }
    }

    private fun heardDirected(raw: String) {
        val agent = Agent.get(service)
        val lower = raw.lowercase().trim()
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
        if (listening) return
        if (service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            openApp()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(service)) {
            note("No speech recogniser on this phone.", true, 3000)
            return
        }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(service).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { paintBubble(hearing = true) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { paintBubble() }
            override fun onError(error: Int) { paintBubble(); flashRing(Ring.ERROR, 800) }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.let { tipInput?.setText(it) }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onResults(results: Bundle?) {
                val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!said.isNullOrBlank()) {
                    hideTip(); Agent.get(service).start(said, goHome = false)
                } else flashRing(Ring.ERROR, 800)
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
