package com.vajra.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The accessibility service: reads the screen as a list of controls and
 * taps, types and scrolls in other apps. Also shows a small overlay bar
 * with the current step, a Stop button and Allow/Deny for risky steps.
 */
class VajraService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: VajraService? = null
        private const val MAX_CONTROLS = 90
    }

    private val main = Handler(Looper.getMainLooper())
    private val nodes = HashMap<Int, AccessibilityNodeInfo>()
    var currentApp: String = ""
        private set

    // ---------- lifecycle ----------

    override fun onServiceConnected() {
        instance = this
        Speaker.init(this)
        Speaker.onSpeakingChanged = { on -> main.post { overlay?.onSpeaking(on) } }
        if (Prefs(this).bubble) setBubbleVisible(true)
        // Hands-free: listen straight away (also after a restart of the phone), so nobody has to tap anything.
        if (Prefs(this).handsFree && Prefs(this).bubble && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            main.postDelayed({ (overlay ?: Overlay(this).also { overlay = it }).let { if (!it.listening) it.setListening(true) } }, 1500)
        Agent.get(this).preload()
        LogUpload.start(this)
        Thread { apps.all() }.start() // read app names now, not during your first command
    }

    /** When the screen of another app last changed (used to wait only as long as needed). */
    @Volatile
    private var lastChangeAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && event.packageName?.toString() != packageName &&
            (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED)
        ) {
            lastChangeAt = System.currentTimeMillis()
            onScreenChanged?.invoke() // Vajra Live: send the new screen within a moment
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) event.packageName?.toString()?.let { pkg ->
                if (pkg != "com.android.systemui" && pkg != "android") synchronized(recent) { recent.remove(pkg); recent.addFirst(pkg); while (recent.size > 6) recent.removeLast() }
            }
        }
        if (event?.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return
            val n = event.parcelableData as? android.app.Notification
            val title = n?.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
            val body = n?.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()
            val text = listOfNotNull(title, body).joinToString(": ").ifBlank { event.text.joinToString(" ") }
            // A media notification (YouTube, Spotify...): remember what was last playing and where.
            if (n != null && (n.category == android.app.Notification.CATEGORY_TRANSPORT || n.extras?.containsKey(android.app.Notification.EXTRA_MEDIA_SESSION) == true))
                MediaState.saw(pkg, try { apps.labelOf(pkg) } catch (_: Exception) { pkg }, title)
            NotificationLog.add(try { apps.labelOf(pkg) } catch (_: Exception) { pkg }, text)
        }
    }
    override fun onInterrupt() {}

    /** Called on every screen change in another app (Vajra Live uses it instead of checking on a timer). */
    @Volatile var onScreenChanged: (() -> Unit)? = null

    override fun onDestroy() {
        main.post { overlay?.destroy(); overlay = null }
        instance = null
        super.onDestroy()
    }

    // ---------- reading the screen ----------

    /** Refreshes the control list and returns it as text for the model. */
    fun snapshot(): String {
        nodes.clear()
        val root = appRoot() ?: return "Active app: (none)\n(no readable window)"
        currentApp = root.packageName?.toString() ?: ""
        val lines = ArrayList<String>()
        lines.add("Active app: $currentApp")
        popupIds.clear(); popupWords.setLength(0); innerBudget = 30
        // Freefall's lesson: what is ON TOP (a menu, dialog, bottom sheet, permission box) is listed first and marked,
        // so the AI uses that and not a control with the same name hidden behind it.
        val layers = try {
            windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { w -> w.root?.let { r -> Triple(w, r, Rect().also { w.getBoundsInScreen(it) }) } }
                .filter { it.second.packageName?.toString() != packageName }
        } catch (_: Exception) { emptyList() }
        val base = layers.maxByOrNull { it.third.width().toLong() * it.third.height() }
        val tops = layers.filter { it !== base && base != null && it.first.layer > base.first.layer }.sortedByDescending { it.first.layer }
        for (t in tops) { val from = nodes.size; walk(t.second, lines, popup = true); (from + 1..nodes.size).forEach { popupIds.add(it) } }
        walk(if (tops.isNotEmpty() && base != null) base.second else root, lines)
        if (nodes.isEmpty()) lines.add("(this screen exposes no readable controls)")
        return lines.joinToString("\n")
    }

    /** The window of the app being controlled, skipping Vajra's own overlay. */
    private fun appRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.packageName != packageName) return active
        return try {
            windows
                .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { it.root }
                .firstOrNull { it.packageName != packageName }
        } catch (_: Exception) {
            null
        } ?: active
    }

    /** Elements that sit in a pop-up, menu or dialog on top, and the words that pop-up shows. */
    private val popupIds = HashSet<Int>()
    private val popupWords = StringBuilder()
    /** Each screen read names at most this many unlabelled rows from their inner text (each costs a few calls). */
    private var innerBudget = 30
    fun inPopup(id: Int) = id in popupIds
    fun popupText(): String = popupWords.toString()

    /** The words inside an element that has none of its own (a list row, a card): what a person reads on it. */
    private fun innerText(n: AccessibilityNodeInfo, depth: Int = 0, acc: MutableList<String> = ArrayList()): List<String> {
        if (depth > 2 || acc.size >= 3) return acc
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val t = (c.text ?: c.contentDescription)?.toString()?.trim().orEmpty()
            if (t.isNotEmpty() && acc.size < 3) acc.add(t.take(40))
            innerText(c, depth + 1, acc)
        }
        return acc
    }

    /**
     * [covered] = words a tappable row above already carries (its name, last message, time). Listing them again as loose
     * text split one chat row into 3-4 elements: a chat list of 10 rows used 40 of the 90 places, the rest of the screen
     * went unseen, and the AI picked a name's text instead of its row.
     */
    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<String>, popup: Boolean = false, covered: Set<String> = emptySet()) {
        if (node == null || nodes.size >= MAX_CONTROLS) return
        var under = covered
        if (node.isVisibleToUser) {
            var text = node.text?.toString()?.trim().orEmpty()
            if (popup && text.isNotEmpty() && popupWords.length < 400) popupWords.append(text.take(120)).append(' ')
            // An empty box shows its hint ("Search", "Message"): that's what a person calls it.
            if (Build.VERSION.SDK_INT >= 26 && node.isEditable) node.hintText?.toString()?.trim()?.let { h ->
                if (h.isNotEmpty() && (text.isEmpty() || text == h)) text = h
            }
            var desc = node.contentDescription?.toString()?.trim().orEmpty()
            var inner: List<String> = emptyList()
            if (text.isEmpty() && desc.isEmpty() && node.isClickable && innerBudget-- > 0) { inner = innerText(node); desc = inner.joinToString(" · ") }
            if (inner.isNotEmpty()) under = inner.map { it.take(40) }.toSet()
            val viewId = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            val loose = !node.isClickable && !node.isEditable && !node.isScrollable && !node.isCheckable
            val repeat = loose && covered.isNotEmpty() && listOf(text, desc).filter { it.isNotEmpty() }.let { l -> l.isNotEmpty() && l.all { it.take(40) in covered } }
            val useful = !repeat && (node.isClickable || node.isEditable || node.isScrollable ||
                node.isCheckable || text.isNotEmpty() || desc.isNotEmpty())
            if (useful) {
                val id = nodes.size + 1
                nodes[id] = node
                val kind = node.className?.toString()?.substringAfterLast('.') ?: "View"
                val label = listOf(text, desc).filter { it.isNotEmpty() }.joinToString(" | ")
                    .ifEmpty { viewId.ifEmpty { "(no label)" } }
                val flags = buildList {
                    if (node.isClickable) add("tap")
                    if (node.isEditable) add("input")
                    if (node.isScrollable) add("scroll")
                    if (node.isCheckable) add(if (node.isChecked) "on" else "off")
                    if (node.isSelected) add("selected")
                    if (!node.isEnabled) add("disabled")
                    if (popup) add("popup")
                }.joinToString(",")
                val r = Rect().also { node.getBoundsInScreen(it) }
                val dm = resources.displayMetrics
                val at = "@${(r.exactCenterX() * 1000 / dm.widthPixels).toInt()},${(r.exactCenterY() * 1000 / dm.heightPixels).toInt()}"
                out.add("[$id] $kind: ${label.take(50)}" + (if (flags.isNotEmpty()) " ($flags)" else "") + " $at")
            }
        }
        for (i in 0 until node.childCount) walk(node.getChild(i), out, popup, under)
    }

    fun hasControl(id: Int) = nodes.containsKey(id)

    /** Which windows are up: changes when a dialog, menu, keyboard-less sheet or another app appears. */
    fun windowKey(): String = try {
        windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .joinToString("|") { (it.root?.packageName ?: "?").toString() + ":" + it.layer }
    } catch (_: Exception) { "" }

    /** Moves a slider (font size, brightness...) to "max", "min" or a percentage. */
    fun setSlider(id: Int, to: String): String {
        val n = nodes[id] ?: throw IllegalArgumentException("No control with id $id on this screen")
        val range = n.rangeInfo
        if (range != null && Build.VERSION.SDK_INT >= 24) {
            val v = when (to) { "max" -> range.max; "min" -> range.min; else -> range.min + (range.max - range.min) * (to.toFloatOrNull() ?: 50f) / 100f }
            val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, v) }
            if (n.act(android.R.id.accessibilityActionSetProgress, args)) return "set to $to"
        }
        // No direct control: step it like a person pressing the arrows.
        val action = if (to == "min") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        var moved = 0
        repeat(12) { if (n.act(action)) moved++ else return@repeat }
        return if (moved > 0) "moved $to" else throw IllegalStateException("that slider can't be moved by Vajra")
    }

    /** Where element [id] of the last snapshot is, in screen pixels (for the numbered screenshot). */
    fun controlBounds(id: Int): Rect? = nodes[id]?.let { n -> Rect().also { n.getBoundsInScreen(it) } }

    /** Element [id]'s words now (re-read live), so an action can refuse if the screen changed under it. */
    fun controlLabel(id: Int): String? = nodes[id]?.let { n ->
        if (!n.refresh()) return null // gone from the screen
        listOfNotNull(n.text, n.contentDescription).joinToString(" | ") { it.toString().trim() }
    }

    /** Ids of the last snapshot, so the screenshot can be numbered the same way. */
    fun controlIds(): Set<Int> = nodes.keys.toSet()

    /** How many readable controls the last snapshot found. */
    fun controlCount() = nodes.size

    fun label(id: Int): String {
        val n = nodes[id] ?: return ""
        return listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).joinToString(" ")
    }

    private fun node(id: Int): AccessibilityNodeInfo =
        nodes[id] ?: throw IllegalArgumentException("No control with id $id on this screen")

    // ---------- actions ----------

    fun click(id: Int, long: Boolean = false): String {
        var n: AccessibilityNodeInfo? = node(id)
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        while (n != null) {
            if ((if (long) n.isLongClickable else n.isClickable) && n.act(action)) {
                return "tapped [$id]"
            }
            n = n.parent
        }
        // Nothing clickable up the tree: tap the centre of the element instead.
        val r = Rect()
        node(id).getBoundsInScreen(r)
        tap(r.exactCenterX(), r.exactCenterY(), if (long) 800L else 60L)
        return "tapped screen at [$id]"
    }

    // ---------- reflexes: the hand feels whether the action landed, without asking any AI ----------

    /** Everything a person would notice changing: words, ticks, selection, focus, windows. */
    fun stateHash(): Int = (currentPackage() + windows.size + visibleNodes().take(120).joinToString("|") { n ->
        (n.text ?: n.contentDescription ?: "").toString().take(24) + (if (n.isChecked) "✓" else "") + (if (n.isSelected) "*" else "") +
            (if (n.isFocused) "^" else "") + (if (n.isExpanded()) "+" else "")
    }).hashCode()

    private fun AccessibilityNodeInfo.isExpanded(): Boolean =
        actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE.id }

    /**
     * Tap, then check: if nothing at all changed, the tap didn't land (custom views often accept the click and ignore
     * it), so the finger taps the element's centre instead. One retry, never for risky buttons. Says honestly if still nothing.
     */
    fun clickChecked(id: Int, long: Boolean, mayRetry: Boolean): String {
        val before = stateHash()
        val r = Rect().also { node(id).getBoundsInScreen(it) }
        showTarget(r.exactCenterX(), r.exactCenterY())
        val first = click(id, long)
        waitForSettle(700, 120)
        if (stateHash() != before) return "$first (screen changed)"
        if (!mayRetry || first.startsWith("tapped screen")) return "failed: $first, but nothing changed on screen"
        tap(r.exactCenterX(), r.exactCenterY(), if (long) 800L else 60L)
        waitForSettle(700, 120)
        return if (stateHash() != before) "tapped [$id] with the finger (screen changed)" else "failed: tapped [$id] twice, but nothing changed on screen"
    }

    /** Type, then read the box back. If the words aren't there, paste them instead. */
    fun typeChecked(id: Int?, text: String, enter: Boolean): String {
        val r = type(id, text, false)
        val box = (if (id != null) nodes[id] else appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT))
        box?.refresh()
        val shown = box?.text?.toString().orEmpty()
        fun squash(x: String) = x.lowercase().replace(Regex("\\s+"), "")
        var result = r
        if (box != null && text.isNotBlank() && !squash(shown).contains(squash(text).take(40))) {
            // Some boxes ignore "set text": paste it like a person would.
            val clip = getSystemService(android.content.ClipboardManager::class.java)
            clip?.setPrimaryClip(android.content.ClipData.newPlainText("vajra", text))
            box.act(AccessibilityNodeInfo.ACTION_FOCUS)
            box.act(AccessibilityNodeInfo.ACTION_PASTE)
            box.refresh()
            result = if (squash(box.text?.toString().orEmpty()).contains(squash(text).take(40))) "pasted ${text.length} characters (checked)"
                else "typed, but the box shows \"${box.text?.toString()?.take(40).orEmpty()}\""
        } else if (box != null) result = "$r (checked)"
        if (enter && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) box?.act(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        return result
    }

    fun type(id: Int?, text: String, enter: Boolean): String {
        val target = if (id != null) node(id) else
            appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: throw IllegalStateException("No text field is focused; give an id")
        if (target.isPassword) throw IllegalStateException("password boxes are typed by you, not Vajra")
        target.act(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!target.act(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            throw IllegalStateException("That control does not accept text")
        }
        if (enter && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            target.act(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return "typed ${text.length} characters"
    }

    fun scroll(id: Int?, direction: String): String {
        val dir = direction.lowercase()
        if (dir in setOf("next", "previous", "left", "right")) {
            // Sideways: swipe the finger right-to-left for the NEXT photo / page / story.
            val dm = resources.displayMetrics
            val y = dm.heightPixels * 0.5f
            val next = dir == "next" || dir == "left"
            if (next) swipe(dm.widthPixels * 0.85f, y, dm.widthPixels * 0.15f, y)
            else swipe(dm.widthPixels * 0.15f, y, dm.widthPixels * 0.85f, y)
            return "swiped to the ${if (next) "next" else "previous"} one"
        }
        val forward = dir in setOf("down", "forward")
        if (id != null) {
            var n: AccessibilityNodeInfo? = node(id)
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            while (n != null) {
                if (n.isScrollable && n.act(action)) return "scrolled $direction"
                n = n.parent
            }
        }
        // Fall back to a swipe in the middle of the screen.
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val (from, to) = if (forward) dm.heightPixels * 0.7f to dm.heightPixels * 0.3f
        else dm.heightPixels * 0.3f to dm.heightPixels * 0.7f
        swipe(x, from, x, to)
        return "swiped $direction"
    }

    fun global(name: String): String {
        val action = when (name) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "power" -> GLOBAL_ACTION_POWER_DIALOG
            "split" -> GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> throw IllegalArgumentException("Unknown key $name")
        }
        performGlobalAction(action)
        return "pressed $name"
    }

    // ---------- seeing the screen ----------

    /**
     * Takes a screenshot (Android 11+), scales it down and saves it as a JPEG in
     * Vajra's private cache. Never leaves the phone. Returns the file path or null.
     */
    /** A full-size screenshot (Android 11+, about one per second), kept on the phone. */
    fun screenBitmap(): android.graphics.Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        repeat(2) { attempt ->
            var bitmap: android.graphics.Bitmap? = null
            val latch = CountDownLatch(1)
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY, mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        try {
                            val hw = android.graphics.Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                            bitmap = hw?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            result.hardwareBuffer.close()
                        } catch (_: Exception) {
                        }
                        latch.countDown()
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                }
            )
            latch.await(3, TimeUnit.SECONDS)
            bitmap?.let { return it }
            if (attempt == 0) Thread.sleep(1100) // Android limits screenshots to about one per second
        }
        return null
    }

    fun screenshotToFile(name: String = "screen.jpg", maxSide: Int = 896): String? {
        val b = screenBitmap() ?: return null
        val scale = maxSide.toFloat() / maxOf(b.width, b.height)
        val small = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(
            b, (b.width * scale).toInt(), (b.height * scale).toInt(), true
        ) else b
        val f = java.io.File(cacheDir, name)
        f.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
        return f.path
    }

    // ---------------- seeing with OCR ----------------

    private val webPackages = setOf("com.android.chrome", "com.chrome.beta", "com.sec.android.app.sbrowser",
        "org.mozilla.firefox", "com.microsoft.emmx", "com.brave.browser", "com.opera.browser")

    /** Is this a screen Android can't describe well (few controls, a web page, a game or canvas)? */
    fun needsEyes(nodes: List<AccessibilityNodeInfo> = visibleNodes()): Boolean =
        nodes.size < 25 || currentPackage() in webPackages ||
            nodes.any { it.className?.toString()?.let { c -> c.contains("WebView") || c.contains("SurfaceView") || c.contains("TextureView") } == true }

    /** Taps words SEEN on the screen (OCR), for things apps don't describe to Android. */
    fun tapSeenText(names: List<String>, fresh: Boolean = true): String? {
        for ((i, n) in names.withIndex()) {
            val w = Ocr.find(this, n, fresh = fresh && i == 0) ?: continue
            gesture(Path().apply { moveTo(w.x.toFloat(), w.y.toFloat()) }, 60L)
            Ocr.forget()
            LogBus.log("Seen on screen and tapped: \"${w.text}\"")
            return w.text
        }
        return null
    }

    /** Runs a finger gesture and waits until it has finished. */
    /** Every node action goes through here, so a stopped task can't keep tapping. */
    private fun AccessibilityNodeInfo.act(action: Int, args: android.os.Bundle? = null): Boolean =
        if (Agent.halting) false else if (args == null) performAction(action) else performAction(action, args)

    fun gesture(path: Path, durationMs: Long, startMs: Long = 0): Boolean {
        if (Agent.halting) return false
        val latch = CountDownLatch(1)
        var ok = false
        val sent = dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, startMs, durationMs)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { ok = true; latch.countDown() }
                override fun onCancelled(g: GestureDescription?) { latch.countDown() }
            }, null
        )
        if (sent) latch.await(durationMs + startMs + 2000, TimeUnit.MILLISECONDS)
        return ok
    }

    /** The whole screen in pixels (status and navigation bars included), as gestures use it. */
    fun screenSize(): android.graphics.Point {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
            return android.graphics.Point(b.width(), b.height())
        }
        val dm = resources.displayMetrics
        return android.graphics.Point(dm.widthPixels, dm.heightPixels)
    }

    /** A finger stroke through many points (drawing with a pencil tool). */
    fun stroke(points: List<Pair<Float, Float>>, durationMs: Long = 500): Boolean {
        if (points.size < 2) return false
        val path = Path().apply { moveTo(points[0].first, points[0].second); points.drop(1).forEach { lineTo(it.first, it.second) } }
        return gesture(path, durationMs)
    }

    /** Press, move and lift: draws a shape in a drawing app, or drags an item. */
    fun drag(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 450): Boolean {
        val path = Path().apply { moveTo(x1, y1); lineTo((x1 + x2) / 2, (y1 + y2) / 2); lineTo(x2, y2) }
        return gesture(path, durationMs)
    }

    /**
     * Real drag-and-drop: press and HOLD at the start (apps only pick an item up after a long press),
     * then move smoothly to the end and let go. Two joined strokes, so the finger never lifts in between.
     */
    fun dragHold(x1: Float, y1: Float, x2: Float, y2: Float, holdMs: Long = 650, moveMs: Long = 600): Boolean {
        if (Agent.halting) return false
        val hold = GestureDescription.StrokeDescription(Path().apply { moveTo(x1, y1); lineTo(x1 + 1, y1 + 1) }, 0, holdMs, true)
        if (!dispatchStroke(hold, holdMs)) return false
        val move = Path().apply {
            moveTo(x1 + 1, y1 + 1)
            for (i in 1..12) lineTo(x1 + 1 + (x2 - x1 - 1) * i / 12f, y1 + 1 + (y2 - y1 - 1) * i / 12f)
        }
        return dispatchStroke(hold.continueStroke(move, 0, moveMs, false), moveMs)
    }

    private fun dispatchStroke(stroke: GestureDescription.StrokeDescription, ms: Long): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        val sent = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(g: GestureDescription?) { latch.countDown() }
        }, null)
        if (sent) latch.await(ms + 2000, TimeUnit.MILLISECONDS)
        return ok
    }

    /**
     * The general finger: press at the first point, optionally HOLD there, then move through the rest and lift.
     * Any one-finger movement is this: tap, long press, drag, drag-and-drop, draw, flick, slider, colour wheel.
     */
    fun finger(points: List<Pair<Float, Float>>, holdMs: Long, moveMs: Long): Boolean {
        if (Agent.halting || points.isEmpty()) return false
        val (x0, y0) = points[0]
        showTarget(x0, y0)
        if (points.size == 1) return gesture(Path().apply { moveTo(x0, y0) }, maxOf(holdMs, moveMs))
        val move = Path().apply { moveTo(x0 + 1, y0 + 1); points.drop(1).forEach { lineTo(it.first, it.second) } }
        if (holdMs <= 0) return stroke(points, moveMs)
        val hold = GestureDescription.StrokeDescription(Path().apply { moveTo(x0, y0); lineTo(x0 + 1, y0 + 1) }, 0, holdMs, true)
        if (!dispatchStroke(hold, holdMs)) return false
        return dispatchStroke(hold.continueStroke(move, 0, moveMs, false), moveMs)
    }

    /** Two fingers at once (pinch to zoom, twist to rotate). */
    fun twoFinger(a: List<Pair<Float, Float>>, b: List<Pair<Float, Float>>, ms: Long = 450): Boolean {
        if (Agent.halting || a.size < 2 || b.size < 2) return false
        fun path(p: List<Pair<Float, Float>>) = Path().apply { moveTo(p[0].first, p[0].second); p.drop(1).forEach { lineTo(it.first, it.second) } }
        val latch = CountDownLatch(1)
        var ok = false
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path(a), 0, ms))
            .addStroke(GestureDescription.StrokeDescription(path(b), 0, ms)).build()
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(d: GestureDescription?) { latch.countDown() }
        }, null)
        if (sent) latch.await(ms + 2000, TimeUnit.MILLISECONDS)
        return ok
    }

    /**
     * A ring where Vajra is about to touch (Freefall's companion): you see what it does, and can say "stop".
     * It never takes touches and never delays the action.
     */
    fun showTarget(x: Float, y: Float) {
        main.post {
            try {
                val wm = getSystemService(android.view.WindowManager::class.java)
                val size = (56 * resources.displayMetrics.density).toInt()
                val ring = object : android.view.View(this) {
                    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        style = android.graphics.Paint.Style.STROKE; strokeWidth = 5 * resources.displayMetrics.density; color = 0xFF4FB3E8.toInt()
                    }
                    override fun onDraw(c: android.graphics.Canvas) { c.drawCircle(width / 2f, height / 2f, width / 2f - p.strokeWidth, p) }
                }
                val lp = android.view.WindowManager.LayoutParams(size, size, android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, android.graphics.PixelFormat.TRANSLUCENT).apply {
                    gravity = android.view.Gravity.TOP or android.view.Gravity.START
                    this.x = (x - size / 2f).toInt(); this.y = (y - size / 2f).toInt()
                }
                wm.addView(ring, lp)
                ring.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setStartDelay(350).setDuration(400).start()
                main.postDelayed({ try { wm.removeView(ring) } catch (_: Exception) {} }, 800)
            } catch (_: Exception) {}
        }
    }

    fun overlayOrNull(): Overlay? = overlay
    fun onMain(block: () -> Unit) { main.post(block) }

    /** The number pad on screen: digit → element (labels "0".."9", read fresh). Nothing is logged. */
    fun digitKeys(): Map<Char, Int> {
        snapshot()
        return nodes.entries.mapNotNull { (id, n) ->
            val l = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
            if (l.length == 1 && l[0].isDigit() && (n.isClickable || n.parent?.isClickable == true)) l[0] to id else null
        }.toMap()
    }

    /** The pad's tick / submit key, if there is one. */
    fun submitKey(): Int? = nodes.entries.firstOrNull { (_, n) ->
        val l = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
        Regex("^(?:✓|✔|submit|done|ok|confirm|enter|proceed|pay)$", RegexOption.IGNORE_CASE).matches(l)
    }?.key

    /** A tap with no ring and no log line (PIN keys must not show where they are pressed). */
    fun tapQuietly(id: Int) {
        val n = nodes[id] ?: return
        if (!n.act(AccessibilityNodeInfo.ACTION_CLICK)) { val r = Rect(); n.getBoundsInScreen(r); tap(r.exactCenterX(), r.exactCenterY(), 60L) }
    }

    /** The element under a point (0-1000 grid) from the last screen read: the smallest tappable one. */
    fun elementAt(x: Int, y: Int): Int? {
        val dm = resources.displayMetrics
        val px = dm.widthPixels * x / 1000; val py = dm.heightPixels * y / 1000
        return nodes.entries.filter { (_, n) -> n.isClickable || n.isEditable || n.isCheckable }
            .mapNotNull { (id, n) -> val r = Rect(); n.getBoundsInScreen(r); if (r.contains(px, py)) id to r.width().toLong() * r.height() else null }
            .minByOrNull { it.second }?.first
    }

    /** Enter / Search / Send on the keyboard, for the box that has the cursor. */
    fun pressEnter(): String {
        val box = appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return "failed: no text box has the cursor"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && box.act(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return "pressed enter"
        return "failed: this box has no enter action"
    }

    /** The middle of an element, in pixels. */
    fun centreOf(id: Int): Pair<Float, Float>? = nodes[id]?.let { n -> val r = Rect(); n.getBoundsInScreen(r); r.exactCenterX() to r.exactCenterY() }

    fun tapPoint(x: Float, y: Float): Boolean = gesture(Path().apply { moveTo(x, y) }, 50L)

    fun doubleTap(x: Float, y: Float) {
        tapPoint(x, y); Thread.sleep(90); tapPoint(x, y)
    }

    /**
     * Adds text at the end of a text box (a note, a message), keeping what's already there.
     * Falls back to pasting when the app's box doesn't accept text from Android directly.
     */
    fun appendText(n: AccessibilityNodeInfo, add: String): Boolean {
        n.act(AccessibilityNodeInfo.ACTION_FOCUS)
        val shown = n.text?.toString().orEmpty()
        val current = if (Build.VERSION.SDK_INT >= 26 && shown == n.hintText?.toString()) "" else shown
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, current + add)
        }
        if (n.act(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            // Cursor to the end, so the next words follow on.
            val end = (current + add).length
            n.act(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, end)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
            })
            return true
        }
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        val latch = CountDownLatch(1)
        main.post { cm.setPrimaryClip(android.content.ClipData.newPlainText("vajra", add)); latch.countDown() }
        latch.await(1, TimeUnit.SECONDS)
        return n.act(AccessibilityNodeInfo.ACTION_PASTE)
    }

    /** Taps a point given as 0-1000 fractions of the screen width and height. */
    fun tapAt(x: Int, y: Int): String {
        val dm = resources.displayMetrics
        val px = dm.widthPixels * x.coerceIn(0, 1000) / 1000f
        val py = dm.heightPixels * y.coerceIn(0, 1000) / 1000f
        showTarget(px, py)
        tap(px, py, 60L)
        return "tapped the screen at ($x, $y)"
    }

    /** Finds a control whose text or description matches and taps it. */
    fun clickByLabel(pattern: Regex): Boolean {
        val root = appRoot() ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val label = (n.contentDescription?.toString() ?: "") + " " + (n.text?.toString() ?: "")
            if (n.isVisibleToUser && pattern.containsMatchIn(label.trim())) {
                var c: AccessibilityNodeInfo? = n
                while (c != null) {
                    if (c.isClickable && c.act(AccessibilityNodeInfo.ACTION_CLICK)) return true
                    c = c.parent
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return false
    }

    fun currentPackage(): String = appRoot()?.packageName?.toString().orEmpty()

    /** Apps you used most recently (newest first), seen from window changes. */
    private val recent = java.util.ArrayDeque<String>()

    /** What else is open and what's playing: so the AI goes back to YouTube instead of searching again. */
    fun backgroundContext(): String {
        val now = currentPackage()
        val others = synchronized(recent) { recent.toList() }.filter { it != now && it != packageName && !it.contains("launcher") }
            .take(4).map { try { apps.labelOf(it) } catch (_: Exception) { it } }
        val playing = getSystemService(android.media.AudioManager::class.java)?.isMusicActive == true
        val media = MediaState.appName?.let { a -> "$a" + (MediaState.title?.let { " \"$it\"" } ?: "") + if (playing) " (playing)" else " (paused or stopped)" }
        return listOfNotNull(if (others.isNotEmpty()) "Also open in the background: " + others.joinToString(", ") else null,
            media?.let { "Media: $it" }).joinToString(". ")
    }

    private fun windowsPackages(): List<String> = try {
        windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root?.packageName?.toString() }
    } catch (_: Exception) { emptyList() }

    // ---------- working inside apps without the AI ----------

    /** Every visible node of the app on screen, top to bottom. */
    fun visibleNodes(): List<AccessibilityNodeInfo> {
        val root = appRoot() ?: return emptyList()
        val out = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && out.size < 800) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser) out.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return out
    }

    /** The words in the app's title bar (top 16% of the screen): a chat's title, a page's name. */
    fun topTexts(): List<String> {
        val h = resources.displayMetrics.heightPixels
        return visibleNodes().mapNotNull { n ->
            val r = Rect().also { n.getBoundsInScreen(it) }
            if (r.top > h * 16 / 100 || r.height() <= 0) return@mapNotNull null
            (n.text ?: n.contentDescription)?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 60 }
        }.distinct().take(12)
    }

    private fun labelOfNode(n: AccessibilityNodeInfo): String {
        val parts = ArrayList<String>()
        n.text?.let { parts.add(it.toString()) }
        n.contentDescription?.let { parts.add(it.toString()) }
        if (Build.VERSION.SDK_INT >= 26) n.hintText?.let { parts.add(it.toString()) }
        n.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ')?.let { parts.add(it) }
        return parts.joinToString(" ").lowercase()
    }

    fun tapNode(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n
        while (c != null) {
            if (c.isClickable && c.act(AccessibilityNodeInfo.ACTION_CLICK)) return true
            c = c.parent
        }
        val r = Rect().also { n.getBoundsInScreen(it) }
        if (r.isEmpty) return false
        tap(r.exactCenterX(), r.exactCenterY(), 60L)
        return true
    }

    /** Taps the first button whose label matches any of the names, best match first. */
    /** "Network & internet" and "network and internet" are the same words to a person. */
    private fun labelKey(s: CharSequence) = s.toString().lowercase().replace("&", " and ")
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    fun tapAnyLabel(names: List<String>, ocrFallback: Boolean = true): String? {
        val nodes = visibleNodes()
        for (name in names) {
            val want = labelKey(name)
            if (want.isEmpty()) continue
            val exact = nodes.firstOrNull { n ->
                listOfNotNull(n.text, n.contentDescription).any { labelKey(it) == want }
            }
            val loose = exact ?: nodes.firstOrNull { n ->
                listOfNotNull(n.text, n.contentDescription).any {
                    val l = labelKey(it)
                    l.length <= want.length + 20 && Regex("\\b${Regex.escape(want)}\\b").containsMatchIn(l)
                }
            }
            if (loose != null && tapNode(loose)) {
                return listOfNotNull(loose.text, loose.contentDescription).firstOrNull()?.toString() ?: name
            }
        }
        // Not described to Android (web pages, games, drawing apps): look for the words on screen.
        // Skipped on normal app screens (it costs a screenshot), so misses there stay instant.
        if (ocrFallback && needsEyes(nodes)) return tapSeenText(names)
        return null
    }

    /** Like a person: if it isn't on screen, scroll down a few times looking for it, then tap it. */
    fun scrollAndTap(names: List<String>, maxScrolls: Int = 5, budgetMs: Long = 6000): String? {
        val scrollables = visibleNodes().filter { it.isScrollable }
        if (scrollables.isEmpty()) return null // nothing to scroll here
        // Already scrolled down (e.g. after going back to a list)? Look above first, like a person would.
        // At the top already: only down (going back up over what was just seen cost up to 10 more scrolls, Dec 19 2026:
        // a missed tap took 20-30 s before the agent got it). The whole search stops after [budgetMs].
        val scrolledDown = scrollables.any { n -> n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD } }
        val t0 = System.currentTimeMillis()
        for (dir in if (scrolledDown) listOf("up", "down") else listOf("down")) {
            for (i in 0 until if (dir == "down") maxScrolls else maxScrolls * 2) {
                if (Agent.halting || System.currentTimeMillis() - t0 > budgetMs) return null
                val before = screenSignature()
                scroll(null, dir)
                waitForSettle(500)
                tapAnyLabel(names, ocrFallback = false)?.let { return it }
                if (screenSignature() == before) break // reached the end this way
            }
        }
        return null
    }

    /**
     * A text box: one whose hint/label matches, else the focused one, else the first one.
     * Password boxes are only returned when asked for explicitly.
     */
    fun findField(hint: Regex? = null, password: Boolean = false): AccessibilityNodeInfo? {
        val fields = visibleNodes().filter { it.isEditable && it.isPassword == password }
        if (hint != null) {
            fields.firstOrNull { hint.containsMatchIn(labelOfNode(it)) }?.let { return it }
            // A label just above or beside the box ("Email" text, then the field)
            val nodes = visibleNodes()
            for ((i, n) in nodes.withIndex()) {
                if (!n.isEditable && hint.containsMatchIn(labelOfNode(n))) {
                    nodes.drop(i + 1).firstOrNull { it.isEditable && it.isPassword == password }?.let { return it }
                }
            }
            if (password) return fields.firstOrNull()
            return null
        }
        return appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable && it.isPassword == password }
            ?: fields.firstOrNull { it.text.isNullOrBlank() || it.text?.toString() == it.hintText?.toString() }
            ?: fields.firstOrNull()
    }

    /** A box to type into: the one in focus, an empty one, any one, or the search bar opened by tapping it. */
    fun findOrOpenField(hint: Regex? = null): AccessibilityNodeInfo? {
        (if (hint != null) findField(hint) ?: findField() else findField())?.let { return it }
        // No text box yet: many screens show a search bar or icon that becomes one when tapped.
        val searchRe = Regex("search|type a message|message|write|enter|find", RegexOption.IGNORE_CASE)
        val opener = visibleNodes().firstOrNull { n ->
            !n.isEditable && searchRe.containsMatchIn(labelOfNode(n)) && (n.isClickable || n.parent?.isClickable == true)
        } ?: return null
        tapNode(opener)
        waitForSettle(900, 150)
        return findField()
    }

    fun typeInto(n: AccessibilityNodeInfo, text: String, enter: Boolean): String {
        if (n.isPassword) throw IllegalStateException("password boxes are typed by you, not Vajra")
        n.act(AccessibilityNodeInfo.ACTION_FOCUS)
        n.act(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!n.act(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) throw IllegalStateException("that box doesn't accept text")
        if (enter && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            n.act(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return "typed it"
    }

    /** Puts the cursor in a box (e.g. the password box) without typing anything. */
    fun focusField(n: AccessibilityNodeInfo) {
        n.act(AccessibilityNodeInfo.ACTION_FOCUS)
        n.act(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /** Uses the open app's own search: tap its search box or icon, type, press search. */
    fun inAppSearch(query: String): Boolean {
        val searchRe = Regex("search|find|look ?up|query", RegexOption.IGNORE_CASE)
        var box = findField(searchRe)
        if (box == null) {
            val icon = visibleNodes().firstOrNull { n ->
                !n.isEditable && searchRe.containsMatchIn(labelOfNode(n)) && (n.isClickable || n.parent?.isClickable == true)
            } ?: return false
            tapNode(icon)
            waitForSettle(1200)
            box = findField(searchRe) ?: findField()
        }
        val b = box ?: return false
        typeInto(b, query, enter = true)
        waitForSettle(2000)
        return true
    }

    /** Taps the first video/song/post in a list (e.g. YouTube results or feed). */
    fun tapFirstMedia(): String? = tapMedia(0)

    /** A short fingerprint of what's on screen, to check that a tap actually did something. */
    fun screenSignature(): String = currentPackage() + "|" +
        visibleNodes().take(60).joinToString("|") { (it.text ?: it.contentDescription ?: "").toString().take(20) }

    /** The on-screen controls, as text lines, for the debug log (never sent anywhere by Vajra). */
    fun dumpScreen(max: Int = 80): String = visibleNodes().take(max).joinToString("\n") { n ->
        val r = Rect().also { n.getBoundsInScreen(it) }
        val id = n.viewIdResourceName?.substringAfterLast('/') ?: ""
        val label = listOfNotNull(n.text, n.contentDescription).joinToString(" / ").replace("\n", " ").take(80)
        "  ${if (n.isClickable) "*" else " "}${if (n.isEditable) "E" else " "} [$id] $label @${r.left},${r.top},${r.width()}x${r.height()}"
    }

    private val adLike = Regex("\\bsponsored\\b|\\bad\\s*[·•]|^ad\\b|\\binstall\\b|\\bshop now\\b|\\bfilter|\\bshorts\\b|\\bmix\\b.*\\bplaylist|\\bchips?\\b", RegexOption.IGNORE_CASE)
    private val mediaLike = Regex("\\b\\d{1,2}:\\d{2}\\b|\\bviews?\\b|\\b\\d+ (?:minutes?|seconds?|hours?)\\b|\\bplay video\\b|\\bwatch\\b|\\bsong\\b|\\bepisode\\b|\\btrack\\b|\\bago\\b",
        RegexOption.IGNORE_CASE)

    private fun clickableCard(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var depth = 0
        while (c != null && depth < 6) { if (c.isClickable) return c; c = c.parent; depth++ }
        return null
    }

    /**
     * Opens the n-th (0 = first) video/song/post on screen, top to bottom, the way a person does:
     * a real finger tap on its thumbnail, then a check that the screen changed (else a click).
     * Already watching? "play the video" presses the player's Play button.
     */
    fun tapMedia(index: Int): String? {
        val dm = resources.displayMetrics
        val all = visibleNodes()
        // On a paused player: its Play button.
        if (index == 0) all.firstOrNull { n ->
            val l = listOfNotNull(n.contentDescription, n.text).joinToString(" ").trim().lowercase()
            l == "play" || l == "play video" || l == "resume" || l.startsWith("play (")
        }?.let { if (tapNode(it)) return "pressed Play" }

        val topLimit = dm.heightPixels * 0.10f
        fun bounds(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }
        val seen = HashSet<String>()
        val cards = ArrayList<AccessibilityNodeInfo>()
        // 1. Cards whose words look like a video/song ("4:32", "1M views", "2 days ago").
        // 2. Then any big tappable card (thumbnail + title).
        val byWords = all.filter { mediaLike.containsMatchIn(labelOfNode(it)) && !adLike.containsMatchIn(labelOfNode(it)) }
            .mapNotNull { clickableCard(it) ?: it }
        val bigOnes = all.filter { n ->
            val r = bounds(n)
            n.isClickable && r.width() > dm.widthPixels * 0.45 && r.height() > dm.heightPixels * 0.09 &&
                !adLike.containsMatchIn(labelOfNode(n)) && !n.isEditable
        }
        for (n in byWords + bigOnes) {
            val r = bounds(n)
            if (r.top < topLimit || r.height() < dm.heightPixels * 0.04 || r.width() < dm.widthPixels * 0.3) continue
            val key = "${r.top / 40}"
            if (seen.add(key)) cards.add(n)
        }
        cards.sortBy { bounds(it).top }
        val pick = cards.getOrNull(index)
        if (pick == null) {
            LogBus.log("No video found. Screen:\n" + dumpScreen())
            return null
        }
        val label = listOfNotNull(pick.contentDescription, pick.text).firstOrNull()?.toString()?.take(60)
            ?: all.firstOrNull { val r = bounds(it); bounds(pick).contains(r) && !it.text.isNullOrBlank() }?.text?.toString()?.take(60)
            ?: "the video"
        val before = screenSignature()
        val r = bounds(pick)
        // A finger tap on the thumbnail (upper part of the card) is what apps respond to best.
        tap(r.exactCenterX(), r.top + r.height() * 0.35f, 60L)
        waitForSettle(1500, 200)
        if (screenSignature() == before) {
            if (!pick.act(AccessibilityNodeInfo.ACTION_CLICK)) tap(r.exactCenterX(), r.exactCenterY(), 60L)
            waitForSettle(1500, 200)
            if (screenSignature() == before) {
                LogBus.log("Tapped \"$label\" but nothing changed. Screen:\n" + dumpScreen())
                return null
            }
        }
        return label
    }

    /**
     * Presses a chat's Send button (WhatsApp, Messages, Telegram...) and checks it went:
     * the message box empties. Returns false if no Send button was found or nothing happened.
     */
    fun pressSend(timeoutMs: Long = 6000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        val sendRe = Regex("^(?:send|send message|send sms|send mms)$", RegexOption.IGNORE_CASE)
        while (System.currentTimeMillis() < end) {
            val btn = visibleNodes().firstOrNull { n ->
                n.viewIdResourceName?.substringAfterLast('/')?.lowercase() in setOf("send", "send_button", "send_message_button", "sendbutton", "conversation_send_button") ||
                    listOfNotNull(n.contentDescription, n.text).any { sendRe.matches(it.toString().trim()) }
            }
            if (btn != null) {
                val box = findField()
                val hadText = box?.text?.toString().orEmpty()
                if (!(clickableCard(btn) ?: btn).act(AccessibilityNodeInfo.ACTION_CLICK)) {
                    val r = Rect().also { btn.getBoundsInScreen(it) }; tap(r.exactCenterX(), r.exactCenterY(), 60L)
                }
                Thread.sleep(600)
                val now = findField()?.text?.toString().orEmpty()
                if (hadText.isEmpty() || now.isEmpty() || now != hadText) return true
                // Still there: a real finger tap.
                val r = Rect().also { btn.getBoundsInScreen(it) }; tap(r.exactCenterX(), r.exactCenterY(), 60L)
                Thread.sleep(600)
                return findField()?.text?.toString().orEmpty() != hadText
            }
            Thread.sleep(200)
        }
        LogBus.log("No Send button found. Screen:\n" + dumpScreen())
        return false
    }

    /**
     * Pastes text where the cursor is, for editors that don't take text from Android directly
     * (Samsung Notes). The clipboard is restored afterwards.
     */
    fun pasteAtCursor(text: String): Boolean {
        val target = appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        val latch = CountDownLatch(1)
        var old: android.content.ClipData? = null
        main.post { try { old = cm.primaryClip } catch (_: Exception) {}; cm.setPrimaryClip(android.content.ClipData.newPlainText("vajra", text)); latch.countDown() }
        latch.await(1, TimeUnit.SECONDS)
        val ok = target.act(AccessibilityNodeInfo.ACTION_PASTE)
        Thread.sleep(150)
        old?.let { o -> main.post { try { cm.setPrimaryClip(o) } catch (_: Exception) {} } }
        return ok
    }

    /** The text box the keyboard is typing into right now, if any. */
    fun focusedField(): AccessibilityNodeInfo? =
        appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable && !it.isPassword }

    /**
     * Waits until the screen has changed and then been still for a moment, instead of a
     * fixed pause. Returns quickly for fast apps; never longer than maxMs.
     */
    fun waitForSettle(maxMs: Long = 1500, quietMs: Long = 140) {
        val start = System.currentTimeMillis()
        while (true) {
            val now = System.currentTimeMillis()
            if (now - start >= maxMs) return
            val last = lastChangeAt
            if (last > start && now - last >= quietMs) return
            Thread.sleep(30)
        }
    }

    /** Taps a labelled button as soon as it appears (e.g. WhatsApp's Send), up to timeoutMs. */
    fun tapWhenReady(label: Regex, timeoutMs: Long = 6000): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (clickByLabel(label)) return true
            Thread.sleep(150)
        }
        return false
    }

    /** All readable text on the current screen, top to bottom (for read aloud / summarise). */
    fun screenText(): String {
        val root = appRoot() ?: return ""
        val out = StringBuilder()
        val seen = HashSet<String>()
        fun walkText(n: AccessibilityNodeInfo?) {
            if (n == null || out.length > 6000) return
            if (n.isVisibleToUser) {
                val t = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
                if (t.length > 1 && seen.add(t)) out.append(t).append('\n')
            }
            for (i in 0 until n.childCount) walkText(n.getChild(i))
        }
        walkText(root)
        return out.toString().trim()
    }

    /**
     * Turns a labelled switch on or off (e.g. the Wi-Fi switch in a settings panel).
     * Returns true if it changed, false if it was already in that state, null if not found.
     */
    /** The on/off switch whose own text or row text matches [label], read fresh from the screen; null if not shown. */
    private fun findSwitch(label: Regex): AccessibilityNodeInfo? {
        val roots = listOfNotNull(appRoot()) + try { windows.mapNotNull { it.root }.filter { it.packageName != packageName } } catch (_: Exception) { emptyList() }
        for (r in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>(); queue.add(r)
            while (queue.isNotEmpty()) {
                val n = queue.removeFirst()
                if (n.isCheckable && n.isVisibleToUser) {
                    val texts = ArrayList<String>()
                    listOfNotNull(n.text, n.contentDescription).forEach { texts.add(it.toString()) }
                    n.parent?.let { p ->
                        for (i in 0 until p.childCount) p.getChild(i)?.let { ch -> listOfNotNull(ch.text, ch.contentDescription).forEach { texts.add(it.toString()) } }
                        listOfNotNull(p.text, p.contentDescription).forEach { texts.add(it.toString()) }
                    }
                    if (texts.any { label.containsMatchIn(it.trim()) }) return n
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    /** Waits up to [ms] for that switch, read fresh each time, to show [on]. */
    private fun switchShows(label: Regex, on: Boolean, ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            Thread.sleep(200)
            if (findSwitch(label)?.isChecked == on) return true
        }
        return false
    }

    /**
     * Flips a settings switch: true = flipped (checked on the screen afterwards), false = it was already that way,
     * null = no such switch, or it didn't change. Waits up to 6 s for a slow settings page to show it.
     */
    fun setSwitch(label: Regex, on: Boolean): Boolean? {
        val end = System.currentTimeMillis() + 6000
        while (System.currentTimeMillis() < end) {
            val n = findSwitch(label)
            if (n == null) { Thread.sleep(400); continue }
            if (n.isChecked == on) return false
            var c: AccessibilityNodeInfo? = n
            while (c != null) { if (c.isClickable && c.act(AccessibilityNodeInfo.ACTION_CLICK)) break; c = c.parent }
            if (switchShows(label, on, 2500)) return true
            // Still the wrong way (some switches ignore an accessibility click): one real finger tap on the switch.
            val again = findSwitch(label) ?: return null
            if (again.isChecked == on) return true
            val r = Rect().also { again.getBoundsInScreen(it) }
            if (r.isEmpty) return null
            tap(r.exactCenterX(), r.exactCenterY(), 60L)
            return if (switchShows(label, on, 2500)) true else null
        }
        return null
    }

    val apps by lazy { AppFinder(this).also { it.refreshInBackground() } }

    /** True when no app is open (home screen, or only Vajra itself). */
    fun isOnHome(): Boolean {
        val p = currentPackage()
        // Empty can mean a pop-up is in front for a moment: only "home" if no app window shows.
        if (p.isEmpty()) return windowsPackages().none { it != packageName && it != apps.homePackage() && it != "com.android.systemui" }
        return p == packageName || p == apps.homePackage() ||
            p == "com.sec.android.app.launcher" || p == "com.google.android.apps.nexuslauncher"
    }

    fun currentAppLabel(): String = currentPackage().let { if (it.isEmpty()) "" else apps.labelOf(it) }

    /**
     * Opens something INSIDE the app on screen: an album, folder, tab, chat or
     * menu item whose label matches. Prefers an exact label, then one that starts
     * with the words, then one that contains them.
     */
    fun openInApp(name: String): String {
        val root = appRoot() ?: throw IllegalStateException("no app on screen")
        val want = name.trim().lowercase()
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser) {
                for (raw in listOfNotNull(n.text?.toString(), n.contentDescription?.toString())) {
                    val l = raw.trim().lowercase()
                    if (l.isEmpty()) continue
                    val score = when {
                        l == want -> 3
                        l.startsWith(want) -> 2
                        l.contains(want) && l.length <= want.length + 25 -> 1
                        else -> 0
                    }
                    if (score > bestScore) { best = n; bestScore = score }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        val target = best ?: throw IllegalStateException("no \"$name\" on this screen")
        var c: AccessibilityNodeInfo? = target
        while (c != null) {
            if (c.isClickable && c.act(AccessibilityNodeInfo.ACTION_CLICK)) return "opened \"$name\""
            c = c.parent
        }
        val r = Rect()
        target.getBoundsInScreen(r)
        tap(r.exactCenterX(), r.exactCenterY(), 60L)
        return "opened \"$name\""
    }

    /**
     * Closes an app: opens Recents and swipes the app's card away, then goes Home.
     * With no name it closes the app currently on screen.
     */
    fun closeApp(appName: String?): String {
        val current = currentPackage()
        val named = if (appName.isNullOrBlank()) null else apps.find(appName)
        val target = named?.packageName ?: current
        if (target.isEmpty() || target == packageName || (isOnHome() && named == null)) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            return "nothing to close; went home"
        }
        val label = apps.labelOf(target)

        // Open Recents and swipe away THIS app's card, found by its name
        // (the card in the middle is often a different app).
        performGlobalAction(GLOBAL_ACTION_RECENTS)
        waitForSettle(1000, 200)
        val dm = resources.displayMetrics
        var swiped = false
        repeat(2) { attempt ->
            if (swiped) return@repeat
            val card = recentsCard(label)
            if (card != null) {
                val r = Rect().also { card.getBoundsInScreen(it) }
                val x = r.exactCenterX().coerceIn(dm.widthPixels * 0.1f, dm.widthPixels * 0.9f)
                val y = r.exactCenterY().coerceIn(dm.heightPixels * 0.3f, dm.heightPixels * 0.7f)
                swipe(x, y, x, dm.heightPixels * 0.02f)
                swiped = true
                Thread.sleep(450)
            } else if (attempt == 0) {
                // The card may be off to one side: scroll the Recents list once and look again.
                swipe(dm.widthPixels * 0.2f, dm.heightPixels * 0.5f, dm.widthPixels * 0.8f, dm.heightPixels * 0.5f)
                Thread.sleep(500)
            }
        }
        performGlobalAction(GLOBAL_ACTION_HOME)
        // Also stop it in the background, so it's really closed even if no card was found.
        Thread.sleep(300)
        try {
            getSystemService(android.app.ActivityManager::class.java).killBackgroundProcesses(target)
        } catch (_: Exception) {
        }
        return "closed $label"
    }

    /** Recents -> "Close all" (Samsung, Pixel and most launchers have that button). */
    fun closeAll(): String {
        performGlobalAction(GLOBAL_ACTION_RECENTS)
        waitForSettle(1200, 200)
        val hit = tapAnyLabel(listOf("close all", "clear all", "clear", "close all apps"))
        Thread.sleep(400)
        if (hit == null) performGlobalAction(GLOBAL_ACTION_HOME)
        return if (hit != null) "closed all apps" else "no \"Close all\" button found; went home"
    }

    /** The Recents card for an app, found by the app name the launcher puts on it. */
    private fun recentsCard(label: String): AccessibilityNodeInfo? {
        val want = label.lowercase()
        val roots = (listOfNotNull(rootInActiveWindow) + try { windows.mapNotNull { it.root } } catch (_: Exception) { emptyList() })
        val dm = resources.displayMetrics
        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty()) {
                val n = queue.removeFirst()
                val l = listOfNotNull(n.text, n.contentDescription).joinToString(" ").lowercase()
                if (n.isVisibleToUser && l.isNotEmpty() && (l == want || l.startsWith(want) || l.contains(want))) {
                    // Walk up to the big card that holds the app name.
                    var card: AccessibilityNodeInfo = n
                    var p = n.parent
                    while (p != null) {
                        val r = Rect().also { p!!.getBoundsInScreen(it) }
                        if (r.height() > dm.heightPixels * 0.3f && r.width() < dm.widthPixels) { card = p; break }
                        p = p.parent
                    }
                    return card
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    /** Presses the camera's shutter (or record) button. */
    fun pressShutter(video: Boolean): Boolean {
        val dm = resources.displayMetrics
        val want = if (video) Regex("record|start recording|video", RegexOption.IGNORE_CASE)
        else Regex("shutter|take (?:a )?(?:picture|photo)|capture|camera button", RegexOption.IGNORE_CASE)
        val end = System.currentTimeMillis() + 4000
        while (System.currentTimeMillis() < end) {
            val hit = visibleNodes().filter { n ->
                want.containsMatchIn(labelOfNode(n)) && (n.isClickable || n.parent?.isClickable == true)
            }.maxByOrNull { n -> Rect().also { n.getBoundsInScreen(it) }.let { it.width() * it.height() } }
            if (hit != null && tapNode(hit)) return true
            Thread.sleep(200)
        }
        // Most camera apps put the shutter at the bottom centre.
        if (currentPackage().contains("camera", ignoreCase = true)) {
            tap(dm.widthPixels / 2f, dm.heightPixels * 0.87f, 60L)
            return true
        }
        return false
    }

    fun screenshot(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) throw IllegalStateException("not supported")
        performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        return "took a screenshot"
    }

    fun lock(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) throw IllegalStateException("not supported")
        performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        return "locked the screen"
    }

    /**
     * Opens any installed app by a spoken name, including Work-profile and
     * Secure Folder apps (e.g. company apps).
     */
    fun launch(appName: String): String {
        if (Agent.halting) throw IllegalStateException("stopped")
        // Phones name the same app differently ("My Files" on Samsung is "Files" on a Pixel).
        val app = apps.find(appName) ?: SAME_APP[appName.lowercase()]?.firstNotNullOfOrNull { apps.find(it) }
        if (app == null) {
            // Like a person: open the app drawer, search for the name, tap the result.
            drawerLaunch(appName)?.let { return it }
            throw IllegalArgumentException(
                "no installed app called '$appName' (closest: ${apps.suggestions(appName).joinToString()})"
            )
        }
        apps.launch(app)
        return "opened ${app.label}"
    }

    private val SAME_APP = mapOf(
        "my files" to listOf("Files", "Files by Google"), "files" to listOf("Files", "My Files", "Files by Google"),
        "gallery" to listOf("Photos", "Google Photos"), "samsung notes" to listOf("Keep Notes", "Google Keep", "Notes"),
        "clock" to listOf("Clock", "Alarm"), "calendar" to listOf("Calendar", "Google Calendar", "Samsung Calendar"),
        "contacts" to listOf("Contacts", "Phone"), "messages" to listOf("Messages", "Google Messages", "Samsung Messages"),
        "internet" to listOf("Chrome", "Samsung Internet"), "galaxy store" to listOf("Play Store"),
    )

    /** Home -> swipe up to all apps -> type the name in its search box -> tap the matching app. */
    fun drawerLaunch(name: String): String? {
        performGlobalAction(GLOBAL_ACTION_HOME)
        waitForSettle(900, 200)
        val dm = resources.displayMetrics
        swipe(dm.widthPixels / 2f, dm.heightPixels * 0.85f, dm.widthPixels / 2f, dm.heightPixels * 0.3f)
        waitForSettle(1200, 200)
        val searchRe = Regex("search", RegexOption.IGNORE_CASE)
        val box = findField(searchRe) ?: run {
            tapAnyLabel(listOf("search", "search apps", "search your phone and more"))
            waitForSettle(900, 200)
            findField(searchRe) ?: findField()
        } ?: return null
        typeInto(box, name, enter = false)
        waitForSettle(1500, 250)
        val want = name.lowercase()
        // Only an app with that name (not "Search the web for ...", not a shortcut or file that mentions it).
        val hit = visibleNodes().filter { n ->
            !n.isEditable && n.isVisibleToUser && listOfNotNull(n.text, n.contentDescription).any {
                val l = it.toString().trim().lowercase(); l == want || (l.startsWith("$want ") && l.split(" ").size <= want.split(" ").size + 2 && !Regex("\\d$").containsMatchIn(l))
            }
        }.minByOrNull { n ->
            val l = (n.text ?: n.contentDescription ?: "").toString().trim().lowercase()
            if (l == want) 0 else if (l.startsWith(want)) 1 else 2
        } ?: return null
        val label = (hit.text ?: hit.contentDescription).toString()
        return if (tapNode(hit)) "opened $label" else null
    }

    // ---------------- "Open with" pickers ----------------

    private val chooserPackages = setOf("android", "com.android.intentresolver", "com.google.android.intentresolver",
        "com.samsung.android.intentresolver", "com.android.internal.app")

    fun onChooser(): Boolean = currentPackage() in chooserPackages

    /**
     * Opens a web page in a real browser without the "Open with" question: Chrome first,
     * then the browser named, then the phone's default. If Android still asks, picks Chrome
     * on that screen like a person would ("Just once").
     */
    fun openWeb(url: String, preferred: String? = null, newTab: Boolean = false): String {
        if (Agent.halting) return "stopped"
        val browsers = listOfNotNull(
            preferred?.let { browserPackage(it) },
            "com.android.chrome", "com.chrome.beta", "com.sec.android.app.sbrowser", "org.mozilla.firefox",
            "com.microsoft.emmx", "com.brave.browser", "com.opera.browser",
        )
        val pkg = browsers.firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
        val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg != null) i.setPackage(pkg)
        // A fresh app id each time makes Chrome (and most browsers) open it in a new tab.
        if (newTab) i.putExtra("create_new_tab", true).putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, "vajra-${System.currentTimeMillis()}")
        val before = currentPackage()
        startActivity(i)
        if (pkg == null) handleChooser(listOf("Chrome", "Samsung Internet", "Google", "Firefox", "Edge"), before)
        return "opened ${if (pkg != null) apps.labelOf(pkg) else "the browser"}"
    }

    private fun browserPackage(name: String): String? = when {
        name.contains("chrome", true) -> "com.android.chrome"
        name.contains("samsung", true) || name.contains("internet", true) -> "com.sec.android.app.sbrowser"
        name.contains("firefox", true) -> "org.mozilla.firefox"
        name.contains("edge", true) -> "com.microsoft.emmx"
        name.contains("brave", true) -> "com.brave.browser"
        name.contains("opera", true) -> "com.opera.browser"
        else -> null
    }

    /**
     * If Android shows "Open with" / "Complete action using" after an intent, taps the first
     * preferred app on it, then "Just once". Returns the app picked, or null if no picker came up.
     */
    fun handleChooser(preferred: List<String>, before: String = "", timeoutMs: Long = 2000): String? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val p = currentPackage()
            if (p in chooserPackages) break
            if (p.isNotEmpty() && p != before && p != packageName) return null // an app opened directly
            Thread.sleep(120)
        }
        if (!onChooser()) return null
        val picked = tapAnyLabel(preferred) ?: return null
        waitForSettle(800, 150)
        if (onChooser()) tapAnyLabel(listOf("just once", "once", "only once"))
        return picked
    }

    private fun tap(x: Float, y: Float, durationMs: Long) {
        val path = Path().apply { moveTo(x, y) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build(),
            null, null
        )
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 350)).build(),
            null, null
        )
    }

    // ---------- floating overlay (bubble + panel) ----------

    private var overlay: Overlay? = null


    fun setBubbleVisible(show: Boolean) = main.post {
        val o = overlay ?: Overlay(this).also { overlay = it }
        if (show) o.showBubble() else o.hideBubble()
    }

    /** Called by the agent when a command starts. */
    fun showOverlay() = main.post {
        (overlay ?: Overlay(this).also { overlay = it }).begin()
    }

    /** Called by the agent with the final result. */
    fun finish(result: String) = main.post { overlay?.result(result) }

    fun hideOverlay() = main.post { overlay?.hidePanel() }

    fun setStatus(text: String) = main.post { overlay?.running(text) }

    /**
     * Shows text the user can edit, with Send / Cancel. Blocks the calling (background)
     * thread; returns the final text, or null if cancelled.
     */
    fun askConfirmText(question: String, text: String): String? {
        var ok = false
        val latch = CountDownLatch(1)
        main.post {
            val o = overlay ?: Overlay(this).also { overlay = it }
            o.onAnswer = { yes -> ok = yes; latch.countDown() }
            o.confirmText(question, text)
        }
        val answered = latch.await(120, TimeUnit.SECONDS)
        if (!answered) main.post { overlay?.onAnswer = null }
        return if (answered && ok) overlay?.lastConfirmedText ?: text else null
    }

    /** A spoken answer to an open yes/no question (Vajra Live passes what it heard here). */
    fun answerByVoice(said: String): Boolean {
        val o = overlay ?: return false
        var done = false
        val latch = CountDownLatch(1)
        main.post { done = o.answerByVoice(said); latch.countDown() }
        latch.await(500, TimeUnit.MILLISECONDS)
        return done
    }

    /** Blocks the calling (background) thread until the user taps Allow or Deny. */
    fun askConfirm(question: String, money: Boolean = false): Boolean {
        LogBus.log("Asked: $question")
        var result = false
        val latch = CountDownLatch(1)
        main.post {
            val o = overlay ?: Overlay(this).also { overlay = it }
            o.onAnswer = { ok -> result = ok; latch.countDown() }
            o.confirm(question, money)
        }
        val answered = latch.await(90, TimeUnit.SECONDS)
        if (!answered) main.post { overlay?.onAnswer = null }
        return answered && result
    }
}
