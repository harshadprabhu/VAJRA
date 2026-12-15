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
        if (Prefs(this).bubble) setBubbleVisible(true)
        Agent.get(this).preload()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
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
     * Closes an app: opens Recents and swipes the app's card away, then goes Home.
     * With no name it closes the app currently on screen.
     */
    fun closeApp(appName: String?): String {
        val current = appRoot()?.packageName?.toString().orEmpty()
        val target = if (appName.isNullOrBlank()) current else findPackage(appName) ?: current
        if (target.isEmpty() || target == packageName) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            return "nothing to close; went home"
        }
        if (target != current) {
            // Bring the named app to the front first so its card is the focused one.
            packageManager.getLaunchIntentForPackage(target)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(it); Thread.sleep(1200)
            }
        }
        performGlobalAction(GLOBAL_ACTION_RECENTS)
        Thread.sleep(900)
        val dm = resources.displayMetrics
        swipe(dm.widthPixels / 2f, dm.heightPixels * 0.5f, dm.widthPixels / 2f, dm.heightPixels * 0.05f)
        Thread.sleep(700)
        performGlobalAction(GLOBAL_ACTION_HOME)
        return "closed ${labelOf(target)}"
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

    private fun labelOf(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    private fun findPackage(appName: String): String? {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        val wanted = appName.trim().lowercase()
        val match = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == wanted }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(wanted) }
        return match?.activityInfo?.packageName
    }

    /** Opens an installed app by (part of) its name, e.g. "WhatsApp" or "camera". */
    fun launch(appName: String): String {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        val wanted = appName.trim().lowercase()
        val match = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == wanted }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(wanted) }
            ?: throw IllegalArgumentException("No installed app called '$appName'")
        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: throw IllegalStateException("'$appName' can't be opened")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return "opened ${match.loadLabel(pm)}"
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
        (overlay ?: Overlay(this).also { overlay = it }).running("Starting...")
    }

    /** Called by the agent with the final result. */
    fun finish(result: String) = main.post { overlay?.result(result) }

    fun hideOverlay() = main.post { overlay?.hidePanel() }

    fun setStatus(text: String) = main.post { overlay?.running(text) }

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
