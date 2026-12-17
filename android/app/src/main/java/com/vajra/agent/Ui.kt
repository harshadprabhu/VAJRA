package com.vajra.agent

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView

/**
 * Vajra's look: forged gunmetal and polished silver with one lightning blue, taken from the logo.
 * Rajdhani (Indian Type Foundry, open licence) for titles and buttons; the phone's own font for reading.
 */
class Ui(private val ctx: Context) {
    companion object {
        val BG = Color.parseColor("#171C21")
        val CARD = Color.parseColor("#20272E")
        val SEAM = Color.parseColor("#313A43")
        val SILVER = Color.parseColor("#E2E8EE")
        val ASH = Color.parseColor("#8C99A6")
        val BLUE = Color.parseColor("#4FB3E8")
        val LIVE = Color.parseColor("#43C85A")
        val EMBER = Color.parseColor("#E5533D")
    }

    val displayFace: Typeface = ctx.resources.getFont(R.font.rajdhani_bold)
    val labelFace: Typeface = ctx.resources.getFont(R.font.rajdhani_semibold)
    private val d = ctx.resources.displayMetrics.density
    fun px(dp: Int) = (dp * d).toInt()
    fun pxf(dp: Float) = dp * d

    fun rounded(fill: Int, radius: Int = 14, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = pxf(radius.toFloat())
        stroke?.let { setStroke(px(1), it) }
    }

    /** Section title: small, tracked capitals. */
    fun title(t: String) = TextView(ctx).apply {
        text = t.uppercase(); typeface = displayFace; textSize = 15f; letterSpacing = 0.16f
        setTextColor(ASH); setPadding(px(4), px(26), 0, px(10))
    }

    fun body(t: String, color: Int = SILVER, size: Float = 15f) = TextView(ctx).apply {
        text = t; textSize = size; setTextColor(color); setLineSpacing(0f, 1.15f)
    }

    fun note(t: String) = body(t, ASH, 13f).apply { setPadding(0, px(2), 0, px(8)) }

    fun card() = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 16, SEAM)
        setPadding(px(16), px(14), px(16), px(14))
    }

    private fun pressable(fill: Int, stroke: Int?, radius: Int) =
        RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), rounded(fill, radius, stroke), null)

    /** The one strong button on a card. */
    fun primary(t: String, onClick: () -> Unit) = Button(ctx).apply {
        text = t.uppercase(); typeface = labelFace; textSize = 17f; letterSpacing = 0.1f
        setTextColor(BG); background = pressable(BLUE, null, 12); isAllCaps = false
        stateListAnimator = null; minHeight = px(52)
        setOnClickListener { onClick() }
    }

    /** Everything else: outlined. */
    fun ghost(t: String, color: Int = SILVER, onClick: () -> Unit) = Button(ctx).apply {
        text = t; typeface = labelFace; textSize = 16f; letterSpacing = 0.04f
        setTextColor(color); background = pressable(Color.TRANSPARENT, SEAM, 12); isAllCaps = false
        stateListAnimator = null; minHeight = px(48)
        setOnClickListener { onClick() }
    }

    fun field(hint: String, value: String, secret: Boolean = false, lines: Int = 1) = EditText(ctx).apply {
        this.hint = hint; setText(value)
        setTextColor(SILVER); setHintTextColor(Color.argb(150, 140, 153, 166)); textSize = 15f
        background = rounded(BG, 12, SEAM); setPadding(px(14), px(12), px(14), px(12))
        inputType = when {
            secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            lines > 1 -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        if (lines > 1) { minLines = lines; gravity = Gravity.TOP or Gravity.START }
    }

    private val toggleTint = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(BLUE, ASH))
    private val trackTint = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.argb(110, 79, 179, 232), SEAM))

    /** A setting: label on the left, switch on the right, optional explanation below. */
    fun switchRow(t: String, sub: String?, on: Boolean, change: (Boolean) -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; setPadding(0, px(6), 0, px(6))
        addView(Switch(ctx).apply {
            text = t; textSize = 15f; setTextColor(SILVER); isChecked = on
            thumbTintList = toggleTint; trackTintList = trackTint
            setOnCheckedChangeListener { _, v -> change(v) }
        })
        sub?.let { addView(note(it).apply { setPadding(0, 0, px(56), 0) }) }
    }

    fun check(t: String, on: Boolean, change: (Boolean) -> Unit) = CheckBox(ctx).apply {
        text = t; textSize = 15f; setTextColor(SILVER); isChecked = on; buttonTintList = toggleTint
        setPadding(px(6), px(8), 0, px(8))
        setOnCheckedChangeListener { _, v -> change(v) }
    }

    fun radio(id: Int, t: CharSequence) = RadioButton(ctx).apply {
        this.id = id; text = t; textSize = 15f; setTextColor(SILVER); buttonTintList = toggleTint
        setPadding(px(6), px(10), 0, px(10))
    }

    fun row(vararg views: View, gap: Int = 10) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = px(gap)
            })
        }
    }

    fun space(dp: Int) = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, px(dp)) }
}

/**
 * The vajra's three prongs, each lit when one thing Vajra needs is ready:
 * Hands (accessibility, so it can tap), Voice (microphone), Brain (an AI to think with).
 * Tap a dark prong to fix it.
 */
class ProngBar(context: Context, private val ui: Ui) : View(context) {
    data class Prong(val name: String, val ready: Boolean, val state: String)

    var prongs: List<Prong> = emptyList()
        set(v) { field = v; contentDescription = v.joinToString(". ") { "${it.name}: ${it.state}" }; invalidate() }
    var onTap: (Int) -> Unit = {}

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ui.pxf(1.5f); strokeJoin = Paint.Join.ROUND }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ui.displayFace; textSize = ui.pxf(15f); letterSpacing = 0.18f; textAlign = Paint.Align.CENTER }
    private val state = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ui.pxf(12f); textAlign = Paint.Align.CENTER }
    private val path = Path()

    init { isClickable = true }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), ui.px(132))
    }

    override fun onDraw(c: Canvas) {
        if (prongs.isEmpty()) return
        val w = width / prongs.size.toFloat()
        val base = ui.pxf(78f)
        prongs.forEachIndexed { i, p ->
            val cx = w * i + w / 2
            // The middle prong is the tallest, like the weapon's central tine.
            val top = if (i == 1) ui.pxf(4f) else ui.pxf(18f)
            val half = ui.pxf(13f)
            path.reset()
            path.moveTo(cx, top)                       // point
            path.lineTo(cx + half, top + ui.pxf(22f))  // shoulder
            path.lineTo(cx + half * 0.62f, base)
            path.lineTo(cx - half * 0.62f, base)
            path.lineTo(cx - half, top + ui.pxf(22f))
            path.close()
            if (p.ready) {
                fill.color = Ui.BLUE; c.drawPath(path, fill)
                line.color = Color.argb(200, 226, 232, 238); c.drawPath(path, line)
            } else {
                fill.color = Ui.CARD; c.drawPath(path, fill)
                line.color = Ui.SEAM; c.drawPath(path, line)
            }
            // A steel band under each prong, as on the logo.
            fill.color = if (p.ready) Ui.SILVER else Ui.SEAM
            c.drawRoundRect(RectF(cx - half * 0.8f, base + ui.pxf(4f), cx + half * 0.8f, base + ui.pxf(8f)), ui.pxf(2f), ui.pxf(2f), fill)
            name.color = if (p.ready) Ui.SILVER else Ui.ASH
            c.drawText(p.name.uppercase(), cx, base + ui.pxf(28f), name)
            state.color = if (p.ready) Ui.LIVE else Ui.EMBER
            c.drawText(p.state, cx, base + ui.pxf(45f), state)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP && prongs.isNotEmpty()) {
            val i = (e.x / (width / prongs.size.toFloat())).toInt().coerceIn(0, prongs.size - 1)
            performClick(); onTap(i)
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
