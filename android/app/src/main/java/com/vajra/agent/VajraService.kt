package com.vajra.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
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
        private const val MAX_CONTROLS = 120
    }

    private val main = Handler(Looper.getMainLooper())
    private val nodes = HashMap<Int, AccessibilityNodeInfo>()
    var currentApp: String = ""
        private set

    // ---------- lifecycle ----------

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        hideOverlay()
        instance = null
        super.onDestroy()
    }

    // ---------- reading the screen ----------

    /** Refreshes the control list and returns it as text for the model. */
    fun snapshot(): String {
        nodes.clear()
        val root = rootInActiveWindow ?: return "Active app: (none)\n(no readable window)"
        currentApp = root.packageName?.toString() ?: ""
        val lines = ArrayList<String>()
        lines.add("Active app: $currentApp")
        walk(root, lines)
        if (nodes.isEmpty()) lines.add("(this screen exposes no readable controls)")
        return lines.joinToString("\n")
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
                out.add("[$id] $kind: ${label.take(80)}" + if (flags.isNotEmpty()) " ($flags)" else "")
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
            rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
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

    // ---------- overlay bar (status, Stop, Allow/Deny) ----------

    private var overlay: LinearLayout? = null
    private var statusView: TextView? = null
    private var allowBtn: Button? = null
    private var denyBtn: Button? = null
    var onStop: (() -> Unit)? = null

    fun showOverlay() = main.post {
        if (overlay != null) return@post
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(235, 20, 20, 30))
            setPadding(24, 16, 24, 16)
        }
        val status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            text = "Vajra is starting..."
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val stop = Button(this).apply {
            text = "Stop"
            setOnClickListener { onStop?.invoke() }
        }
        val allow = Button(this).apply { text = "Allow"; visibility = View.GONE }
        val deny = Button(this).apply { text = "Deny"; visibility = View.GONE }
        row.addView(stop); row.addView(allow); row.addView(deny)
        bar.addView(status); bar.addView(row)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM }
        wm.addView(bar, lp)
        overlay = bar; statusView = status; allowBtn = allow; denyBtn = deny
    }

    fun hideOverlay() = main.post {
        overlay?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        overlay = null; statusView = null; allowBtn = null; denyBtn = null
    }

    fun setStatus(text: String) = main.post { statusView?.text = text }

    /** Blocks the calling (background) thread until the user taps Allow or Deny. */
    fun askConfirm(question: String): Boolean {
        var result = false
        val latch = CountDownLatch(1)
        main.post {
            statusView?.text = "Allow this?\n$question"
            allowBtn?.visibility = View.VISIBLE
            denyBtn?.visibility = View.VISIBLE
            allowBtn?.setOnClickListener { result = true; latch.countDown() }
            denyBtn?.setOnClickListener { result = false; latch.countDown() }
        }
        val answered = latch.await(90, TimeUnit.SECONDS)
        main.post {
            allowBtn?.visibility = View.GONE
            denyBtn?.visibility = View.GONE
        }
        return answered && result
    }
}
