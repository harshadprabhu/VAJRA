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
    /** Hands-free: the question is read out, and "yes"/"no" answers it (also when Vajra Live has the microphone). */
    private fun sayQuestion(q: String) {
        // A money question already says "say approve"; adding "say yes or no" contradicted it.
        Speaker.speak(q.take(200) + if (moneyConfirm || Regex("\\bsay (?:approve|yes|no)\\b", RegexOption.IGNORE_CASE).containsMatchIn(q)) "" else " Say yes or no.")
    }

    /** A spoken yes/no for an open question. True if it was one. */
    fun answerByVoice(said: String): Boolean {
        if (mode != Mode.CONFIRM) return false
        when (Voice.answer(said, money = moneyConfirm)) {
            true -> answer(true)
            false -> answer(false)
            null -> {
                // Money moves only on a clear "approve"; anything else gets the question again.
                if (!moneyConfirm) return false
                sayQuestion("To send the money, say approve. Or say cancel.")
            }
        }
        return true
    }

    /** The open question is about money: only "approve" (not "ok"/"yeah") lets it through. */
    private var moneyConfirm = false

    fun confirm(question: String, money: Boolean = false) {
        moneyConfirm = money
        sayQuestion(question)
        confirmEditable = false
        val col = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tipText(question, lines = 5))
        // Money is approved by voice only (Harshad: "an audio approval, not a tick"): no ✓ / ✕ to confuse it.
        if (!money) col.addView(yesNo())
        mode = Mode.CONFIRM
        showTip(col, focusable = false)
    }

    /** Editable text (e.g. a message) with ✓ / ✕; only used when "Ask me before sending" is on. */
    fun confirmText(question: String, text: String) {
        sayQuestion("$question $text")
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
            quiet.stop()
            ears?.stop(); ears = null
            live?.stop(); live = null
            loopRecognizer?.cancel()
            loopRecognizer?.destroy()
            loopRecognizer = null
            ListenService.stop(service)
            LogBus.log("Muted.")
        }
    }

    /**
     * For a spoken PIN: every cloud listener (Gemini Live, AI ears) and the always-on recogniser stop, so the PIN is heard
     * only by the phone's own on-device recogniser. Returns whether listening was on, to put it back afterwards.
     */
    fun pauseForPrivateSpeech(): Boolean { val was = listening; if (was) setListening(false); return was }
    fun resumeAfterPrivateSpeech(was: Boolean) { if (was) setListening(true) }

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
            onStart = { Venus.wake(Prefs(service)); bubble?.post { paintBubble(hearing = true); speechStartAt = System.currentTimeMillis() } },
            onFinal = { text, ms, who, snr -> bubble?.post {
                paintBubble()
                earsFailures = 0
                if (text.isBlank()) return@post
                LogBus.log("Speech ($who): \"$text\" ready $ms ms after you stopped, %.0f dB above the room".format(snr))
                heard(text, snr)
            } },
            onFail = { why -> bubble?.post {
                paintBubble()
                earsFailures++
                LogBus.log("AI ears: $why"); hearingProblem = "AI ears: $why"
                if (!aiEarsOn() && listening) {
                    LogBus.log("AI ears failed 3 times: using the phone's recogniser for now.")
                    ears?.stop(); ears = null; scheduleRestart(300)
                }
            } },
            // Acting while you talk with AI ears too (it used to need Live or the phone recogniser, so it never ran here):
            // each pause's transcript so far. Never while a video plays (its words aren't you) or a question waits.
            onPartial = { t -> if (!mediaPlaying() && mode != Mode.CONFIRM && !Speaker.speaking) reactive.feedLater(t) },
            // Freefall: start as soon as the request is complete. Here "complete" = the instant rules fully understand
            // a short sentence; anything for the AI agent waits for the end of speech as before.
            isComplete = { t ->
                val prefs = Prefs(service)
                val n = Lang.normalise(t)
                !prefs.wakeWord && Sessions.active == null &&
                    EarsText.completeNow(n, Router.plan(n, Ctx(onHome = service.isOnHome(), app = service.currentAppLabel())))
            },
        ).also { it.start() }
        LogBus.log("Listening with AI ears (${Stt.providers(Prefs(service)).joinToString(", ") { Providers.info(it).name }}).")
    }

    // ---------------- Vajra Live ----------------

    private var live: LiveSession? = null
    @Volatile private var liveFailures = 0
    @Volatile private var liveFailedAt = 0L

    /**
     * Live is the main hearing (Harshad, Dec 19 2026), now told your saved names. When it fails, AI ears (Groq/Mistral)
     * take over at once, and Live is tried again when listening restarts 10+ minutes later; with no AI ears, Live retries once, then the phone
     * recogniser. (Before: two failures switched Live off until the phone restarted.)
     */
    private fun liveOn(): Boolean {
        val prefs = Prefs(service)
        if (!(prefs.liveMode && prefs.mode != Prefs.MODE_LOCAL_ONLY && prefs.usable(Providers.GEMINI))) return false
        if (liveFailures == 0) return true
        val backup = prefs.aiEars && earsFailures < 3 && Stt.providers(prefs).isNotEmpty()
        if (System.currentTimeMillis() - liveFailedAt > 10 * 60_000L) { liveFailures = 0; return true }
        return !backup && liveFailures < 2
    }

    private fun startLive() {
        if (live?.running == true) return
        loopRecognizer?.cancel(); loopRecognizer?.destroy(); loopRecognizer = null
        ears?.stop(); ears = null
        live = LiveSession(service) { why ->
            bubble?.post {
                liveFailures++; liveFailedAt = System.currentTimeMillis(); hearingProblem = "Gemini Live: $why"
                live = null
                LogBus.log("Vajra Live stopped ($why); " + (if (aiEarsOn()) "AI ears take over; Live is tried again later." else "using the normal path."))
                if (listening) scheduleRestart(500)
            }
        }.also { it.start() }
        paintBubble(hearing = true)
    }

    /** Acting while you talk (phone recogniser path; Live has its own). */
    private val reactive by lazy { Reactive(service) }

    // ---- the phone recogniser fallback, without its endless start/stop tones (Dec 20 2026) ----
    /** Silent listening between requests: the recogniser (which beeps) starts only when someone starts speaking. */
    private val quiet by lazy { QuietWait({ mediaPlaying() }) { bubble?.post { silentRuns = 0; if (listening) listenLoop() } } }
    /** Recogniser runs in a row that ended in silence (no one spoke). */
    @Volatile private var silentRuns = 0
    @Volatile private var spokeThisRun = false
    @Volatile private var hearingProblem = ""
    @Volatile private var fallbackToldAt = 0L

    /** Once in a while, say why Vajra is on the phone's own recogniser (it used to happen silently). */
    private fun tellFallback() {
        val now = System.currentTimeMillis()
        if (now - fallbackToldAt < 30 * 60_000L) return
        fallbackToldAt = now
        val why = hearingProblem.ifBlank { "Gemini Live and AI ears aren't set up or switched on" }
        LogBus.log("Hearing: using the phone's own recogniser ($why). It plays a tone each time it starts and stops; between requests Vajra now waits silently.")
        if (Prefs(service).speak) Speaker.speak("Gemini Live isn't available right now, so I'm listening with the phone's own recogniser.")
    }

    private fun listenLoop() {
        if (!listening) return
        if (liveOn()) { quiet.stop(); startLive(); return }
        if (aiEarsOn()) { quiet.stop(); startEars(); return }
        tellFallback()
        // In a quiet room the recogniser gives up after a few seconds and is restarted: a start and an end tone every few
        // seconds. After one silent run, wait silently with Vajra's own listener until someone speaks.
        if (silentRuns >= 1 && Sessions.active == null && mode != Mode.CONFIRM) {
            if (!quiet.waiting) { loopRecognizer?.cancel(); quiet.start() }
            paintBubble(hearing = false)
            return
        }
        spokeThisRun = false
        val r = loopRecognizer ?: SpeechRecognizer.createSpeechRecognizer(service).also { loopRecognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() { spokeThisRun = true; paintBubble(hearing = true); speechStartAt = System.currentTimeMillis() }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { paintBubble(); speechEndAt = System.currentTimeMillis() }
            override fun onPartialResults(partialResults: Bundle?) {
                // Act while you talk (no wake word needed only when the wake word is off, as for any command).
                if (mode == Mode.CONFIRM || Sessions.active != null || Prefs(service).wakeWord || Agent.get(service).running || mediaPlaying()) return
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { reactive.feedLater(it) }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                paintBubble()
                // Nobody spoke this time: the next wait is silent (QuietWait), not another beeping run.
                if ((error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) && !spokeThisRun) silentRuns++
                else silentRuns = 0
                if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                    error == SpeechRecognizer.ERROR_CLIENT
                ) {
                    loopRecognizer?.destroy(); loopRecognizer = null
                    scheduleRestart(600)
                } else scheduleRestart(120)
            }
            override fun onResults(results: Bundle?) {
                paintBubble()
                // The recogniser's own best guess, as it is: no second-guessing layers.
                val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (said.isNotEmpty()) { logSpeechTiming(said); heard(said) }
                silentRuns = if (said.isEmpty() && !spokeThisRun) silentRuns + 1 else 0
                scheduleRestart(120)
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            // The online recogniser is far more accurate (Indian English, names, Hinglish); it falls back to
            // the offline one by itself when there's no network.
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS,
                    ArrayList(VoiceIn.names(service, service.apps).take(100)))
            }
            // The end of a request: 1 s of quiet. (0.45 s split "send the best route from Dapoli ..." at a thinking pause
            // into pieces that each ran on their own, Dec 20 2026.)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 300L)
        }
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            scheduleRestart(1000)
        }
    }

    /** Speed log: how long the phone's recogniser took after you stopped talking. */
    private fun logSpeechTiming(said: String) {
        val now = System.currentTimeMillis()
        if (speechEndAt > 0) LogBus.log("Speech: \"$said\" ready ${now - speechEndAt} ms after you stopped" +
            (if (speechStartAt > 0) " (you spoke for ${speechEndAt - speechStartAt} ms)" else "") +
            " [phone recogniser]")
        speechEndAt = 0; speechStartAt = 0
    }

    @Volatile private var speechStartAt = 0L
    @Volatile private var speechEndAt = 0L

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
     * far-away or long speech is ignored.
     */
    private fun heard(raw: String, snrDb: Double = 99.0) {
        if (Speaker.speaking || System.currentTimeMillis() - Speaker.lastSpokeAt < 700) { reactive.dropLater(); return }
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
            EarsText.Verdict.IGNORE -> { reactive.dropLater(); LogBus.log("Ignored (sounded like the video, not you): ${t.take(60)}") }
        }
    }

    private fun heardDirected(raw: String) {
        val agent = Agent.get(service)
        val lower = raw.lowercase().trim()
        // Hands-free answers to "Allow this?" / "Send?"
        if (mode == Mode.CONFIRM) { reactive.dropLater(); answerByVoice(lower); return }
        if (Regex("^(?:stop talking|shut up|quiet|be quiet|chup)").containsMatchIn(lower)) { reactive.dropLater(); Speaker.stop(); return }
        if (agent.running) {
            reactive.dropLater()
            if (Regex("\\b(stop|cancel|abort|wait|enough)\\b").containsMatchIn(lower)) agent.stop()
            return // ignore other speech while a command is running
        }
        var command = raw
        // While taking notes or drawing, everything you say is for that: no "Vajra" needed.
        if (Prefs(service).wakeWord && Sessions.active == null) {
            val m = Regex("^(?:hey |ok |okay )?(?:vajra|vajr|bajra|wajra|vadra)[,.!]?\\s*(.*)$",
                RegexOption.IGNORE_CASE).matchEntire(raw.trim()) ?: run { reactive.dropLater(); return }
            command = m.groupValues[1]
            if (command.isBlank()) { reactive.dropLater(); return }
        }
        LogBus.log("Heard: $command")
        // Parts already done while you were talking: only the rest runs now. (Worked out off the main thread: it waits for
        // the early steps, which may need the main thread themselves; doing it here froze the app.)
        if (Prefs(service).actWhileTalking) {
            val said = command
            reactive.finishLater(said) { rest, doneNow, acted ->
                bubble?.post {
                    if (!acted) agent.start(said, goHome = false)
                    else if (rest.isBlank()) {
                        val msg = "Done: " + doneNow.joinToString("; ") + "."
                        LogBus.log("Result: $msg"); if (Prefs(service).speak) Speaker.speak(msg)
                    } else {
                        if (doneNow.isNotEmpty()) LogBus.log("Done while you talked: ${doneNow.joinToString("; ")}")
                        agent.start(rest, goHome = false)
                    }
                } ?: run { if (!acted) agent.start(said, goHome = false) else if (rest.isNotBlank()) agent.start(rest, goHome = false) }
            }
            return
        }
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
