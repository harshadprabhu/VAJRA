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
        private const val MAX_CONTROLS = 70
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
        Agent.get(this).preload()
    }

    /** When the screen of another app last changed (used to wait only as long as needed). */
    @Volatile
    private var lastChangeAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && event.packageName?.toString() != packageName &&
            (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        ) lastChangeAt = System.currentTimeMillis()
        if (event?.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return
            val n = event.parcelableData as? android.app.Notification
            val title = n?.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
            val body = n?.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()
            val text = listOfNotNull(title, body).joinToString(": ").ifBlank { event.text.joinToString(" ") }
            NotificationLog.add(try { apps.labelOf(pkg) } catch (_: Exception) { pkg }, text)
        }
    }
    override fun onInterrupt() {}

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
        walk(root, lines)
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

    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null || nodes.size >= MAX_CONTROLS) return
        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            val useful = node.isClickable || node.isEditable || node.isScrollable ||
                node.isCheckable || text.isNotEmpty() || desc.isNotEmpty()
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
                }.joinToString(",")
                val r = Rect().also { node.getBoundsInScreen(it) }
                val dm = resources.displayMetrics
                val at = "@${(r.exactCenterX() * 1000 / dm.widthPixels).toInt()},${(r.exactCenterY() * 1000 / dm.heightPixels).toInt()}"
                out.add("[$id] $kind: ${label.take(50)}" + (if (flags.isNotEmpty()) " ($flags)" else "") + " $at")
            }
        }
        for (i in 0 until node.childCount) walk(node.getChild(i), out)
    }

    fun hasControl(id: Int) = nodes.containsKey(id)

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
            if ((if (long) n.isLongClickable else n.isClickable) && n.performAction(action)) {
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

    fun type(id: Int?, text: String, enter: Boolean): String {
        val target = if (id != null) node(id) else
            appRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: throw IllegalStateException("No text field is focused; give an id")
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            throw IllegalStateException("That control does not accept text")
        }
        if (enter && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return "typed ${text.length} characters"
    }

    fun scroll(id: Int?, direction: String): String {
        val forward = direction.lowercase() in setOf("down", "forward", "right", "next")
        if (id != null) {
            var n: AccessibilityNodeInfo? = node(id)
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            while (n != null) {
                if (n.isScrollable && n.performAction(action)) return "scrolled $direction"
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
    fun screenshotToFile(name: String = "screen.jpg", maxSide: Int = 896): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        repeat(2) { attempt ->
            var bitmap: android.graphics.Bitmap? = null
            val latch = CountDownLatch(1)
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY, mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        try {
                            val hw = android.graphics.Bitmap.wrapHardwareBuffer(
                                result.hardwareBuffer, result.colorSpace
                            )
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
            val b = bitmap
            if (b != null) {
                val scale = maxSide.toFloat() / maxOf(b.width, b.height)
                val small = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(
                    b, (b.width * scale).toInt(), (b.height * scale).toInt(), true
                ) else b
                val f = java.io.File(cacheDir, name)
                f.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
                return f.path
            }
            if (attempt == 0) Thread.sleep(1100) // Android limits screenshots to about one per second
        }
        return null
    }

    /** Taps a point given as 0-1000 fractions of the screen width and height. */
    fun tapAt(x: Int, y: Int): String {
        val dm = resources.displayMetrics
        val px = dm.widthPixels * x.coerceIn(0, 1000) / 1000f
        val py = dm.heightPixels * y.coerceIn(0, 1000) / 1000f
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
                    if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                    c = c.parent
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return false
    }

    fun currentPackage(): String = appRoot()?.packageName?.toString().orEmpty()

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
    fun setSwitch(label: Regex, on: Boolean): Boolean? {
        repeat(3) {
            val root = appRoot()
            val windowsRoots = try { windows.mapNotNull { it.root } } catch (_: Exception) { emptyList() }
            for (r in listOfNotNull(root) + windowsRoots) {
                val queue = ArrayDeque<AccessibilityNodeInfo>()
                queue.add(r)
                while (queue.isNotEmpty()) {
                    val n = queue.removeFirst()
                    if (n.isCheckable && n.isVisibleToUser) {
                        // A switch's label is its own text or a nearby text in the same row.
                        val texts = ArrayList<String>()
                        listOfNotNull(n.text, n.contentDescription).forEach { texts.add(it.toString()) }
                        n.parent?.let { p ->
                            for (i in 0 until p.childCount) p.getChild(i)?.let { ch ->
                                listOfNotNull(ch.text, ch.contentDescription).forEach { texts.add(it.toString()) }
                            }
                            listOfNotNull(p.text, p.contentDescription).forEach { texts.add(it.toString()) }
                        }
                        if (texts.any { label.containsMatchIn(it.trim()) }) {
                            if (n.isChecked == on) return false
                            var c: AccessibilityNodeInfo? = n
                            while (c != null) {
                                if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                                c = c.parent
                            }
                        }
                    }
                    for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
                }
            }
            Thread.sleep(400)
        }
        return null
    }

    val apps by lazy { AppFinder(this) }

    /** True when no app is open (home screen, or only Vajra itself). */
    fun isOnHome(): Boolean {
        val p = currentPackage()
        return p.isEmpty() || p == packageName || p == apps.homePackage() ||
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
            if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "opened \"$name\""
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
        if (target.isEmpty() || target == packageName || isOnHome() && named == null) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            return "nothing to close; went home"
        }
        if (named != null && target != current) {
            // Bring the named app to the front first so its card is the focused one.
            apps.launch(named); waitForSettle(1500)
        }
        performGlobalAction(GLOBAL_ACTION_RECENTS)
        waitForSettle(900, 200)
        val dm = resources.displayMetrics
        swipe(dm.widthPixels / 2f, dm.heightPixels * 0.5f, dm.widthPixels / 2f, dm.heightPixels * 0.05f)
        Thread.sleep(400)
        performGlobalAction(GLOBAL_ACTION_HOME)
        return "closed ${apps.labelOf(target)}"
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
        val app = apps.find(appName)
            ?: throw IllegalArgumentException(
                "no installed app called '$appName' (closest: ${apps.suggestions(appName).joinToString()})"
            )
        apps.launch(app)
        return "opened ${app.label}"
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

    /** Blocks the calling (background) thread until the user taps Allow or Deny. */
    fun askConfirm(question: String): Boolean {
        var result = false
        val latch = CountDownLatch(1)
        main.post {
            val o = overlay ?: Overlay(this).also { overlay = it }
            o.onAnswer = { ok -> result = ok; latch.countDown() }
            o.confirm(question)
        }
        val answered = latch.await(90, TimeUnit.SECONDS)
        if (!answered) main.post { overlay?.onAnswer = null }
        return answered && result
    }
}
