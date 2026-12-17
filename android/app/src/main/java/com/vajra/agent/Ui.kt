package com.vajra.agent

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Vajra's look: frosted glass over a slow lightning-blue aurora, on deep night.
 * One accent (the logo's blue, as a gradient), soft glows, pill buttons that press like hardware.
 */
class Ui(val ctx: Context) {
    companion object {
        val NIGHT = Color.parseColor("#0A0E13")
        val NIGHT2 = Color.parseColor("#0F1620")
        val TEXT = Color.parseColor("#F2F5F8")
        val SUB = Color.parseColor("#9AA6B2")
        val FAINT = Color.parseColor("#66727F")
        val BLUE = Color.parseColor("#4FB3E8")
        val BLUE_HI = Color.parseColor("#7DD3FC")
        val BLUE_DEEP = Color.parseColor("#3B82F6")
        val INDIGO = Color.parseColor("#3B4FD8")
        val GOOD = Color.parseColor("#4ADE80")
        val BAD = Color.parseColor("#F87171")
        fun white(a: Float) = Color.argb((a * 255).toInt(), 255, 255, 255)
        fun alpha(c: Int, a: Float) = Color.argb((a * 255).toInt(), Color.red(c), Color.green(c), Color.blue(c))
    }

    val brand: Typeface = ctx.resources.getFont(R.font.rajdhani_bold)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val d = ctx.resources.displayMetrics.density
    fun px(dp: Int) = (dp * d).toInt()
    fun pxf(dp: Float) = dp * d

    // ---------- Text ----------
    fun text(t: CharSequence, size: Float = 15f, color: Int = TEXT, face: Typeface = regular) = TextView(ctx).apply {
        text = t; textSize = size; setTextColor(color); typeface = face; setLineSpacing(0f, 1.18f)
    }
    fun sub(t: CharSequence) = text(t, 13f, SUB)
    fun section(t: String) = text(t, 13f, SUB, medium).apply {
        letterSpacing = 0.02f; setPadding(px(6), px(28), 0, px(10))
    }

    // ---------- Surfaces ----------
    fun glass(radius: Int = 24) = GlassDrawable(pxf(radius.toFloat()), pxf(1f))
    fun card(padH: Int = 18, padV: Int = 16) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glass()
        setPadding(px(padH), px(padV), px(padH), px(padV))
    }
    fun divider() = View(ctx).apply {
        setBackgroundColor(white(0.07f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1)).apply { topMargin = px(4); bottomMargin = px(4) }
    }
    fun space(dp: Int) = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, px(dp)) }

    // ---------- Buttons ----------
    private fun pressFeel(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setInterpolator(OvershootInterpolator(2.5f)).setDuration(260).start()
            }
            false
        }
    }

    /** The one strong action: a glowing blue pill with a lit top edge. */
    fun primary(t: String, onClick: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 16f; typeface = medium; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        letterSpacing = 0.01f
        val r = pxf(100f)
        val fill = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(BLUE_HI, BLUE, BLUE_DEEP)).apply { cornerRadius = r }
        val shine = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(white(0.38f), white(0.0f), white(0f))).apply {
            cornerRadius = r; setStroke(px(1), white(0.28f))
        }
        background = RippleDrawable(ColorStateList.valueOf(white(0.3f)), LayerDrawable(arrayOf(fill, shine)), null)
        minHeight = px(54); setPadding(px(22), 0, px(22), 0)
        elevation = pxf(10f)
        if (Build.VERSION.SDK_INT >= 28) { outlineSpotShadowColor = BLUE; outlineAmbientShadowColor = BLUE }
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        isClickable = true; isFocusable = true
        pressFeel(this)
        setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); onClick() }
    }

    /** Secondary actions: a frosted pill. */
    fun glassButton(t: String, color: Int = TEXT, onClick: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 15f; typeface = medium; setTextColor(color); gravity = Gravity.CENTER
        background = RippleDrawable(ColorStateList.valueOf(white(0.18f)), GlassDrawable(pxf(100f), pxf(1f), fillTop = 0.11f, fillBottom = 0.06f), null)
        minHeight = px(48); setPadding(px(18), 0, px(18), 0)
        isClickable = true; isFocusable = true
        pressFeel(this)
        setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); onClick() }
    }

    /** A small status pill: coloured dot + word. */
    fun pill(t: String, color: Int) = TextView(ctx).apply {
        text = "●  $t"; textSize = 12f; typeface = medium; setTextColor(color)
        background = GradientDrawable().apply { cornerRadius = pxf(100f); setColor(alpha(color, 0.13f)); setStroke(px(1), alpha(color, 0.35f)) }
        setPadding(px(10), px(4), px(11), px(5))
    }

    fun field(hint: String, value: String, secret: Boolean = false) = EditText(ctx).apply {
        this.hint = hint; setText(value); textSize = 15f
        setTextColor(TEXT); setHintTextColor(FAINT)
        background = GradientDrawable().apply { cornerRadius = pxf(16f); setColor(Color.argb(90, 0, 0, 0)); setStroke(px(1), white(0.10f)) }
        setPadding(px(16), px(14), px(16), px(14))
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    }

    fun row(vararg views: View, gap: Int = 10) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = px(gap) })
        }
    }

    /** A list row: round icon, title + subtitle, something on the right. */
    fun listRow(icon: String, title: CharSequence, subtitle: CharSequence?, trailing: View?, iconTint: Int = BLUE) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, px(10), 0, px(10))
        addView(TextView(ctx).apply {
            text = icon; textSize = 16f; gravity = Gravity.CENTER; setTextColor(iconTint); typeface = medium
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(alpha(iconTint, 0.14f)); setStroke(px(1), alpha(iconTint, 0.30f)) }
        }, LinearLayout.LayoutParams(px(40), px(40)))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(14), 0, px(10), 0)
            addView(text(title, 15.5f, TEXT, medium))
            subtitle?.let { addView(text(it, 13f, SUB)) }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        trailing?.let { addView(it) }
    }

    /** A setting with a switch on the right. */
    fun toggleRow(title: String, subtitle: String?, on: Boolean, change: (Boolean) -> Unit): LinearLayout {
        val t = Toggle(this, on, change)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(10), 0, px(10))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; setPadding(0, 0, px(14), 0)
                addView(text(title, 15.5f, TEXT, medium))
                subtitle?.let { addView(text(it, 13f, SUB)) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(t, LinearLayout.LayoutParams(px(52), px(32)))
            setOnClickListener { t.flip() }
        }
    }
}

/** Frosted glass: a faint white fill, a top-lit hairline border and a highlight along the top edge. */
class GlassDrawable(
    private val radius: Float, private val stroke: Float,
    private val fillTop: Float = 0.085f, private val fillBottom: Float = 0.035f,
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke }
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke }
    private val r = RectF()

    override fun onBoundsChange(b: android.graphics.Rect) {
        val h = b.height().toFloat()
        fill.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.top + h, Ui.white(fillTop), Ui.white(fillBottom), Shader.TileMode.CLAMP)
        edge.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.top + h, Ui.white(0.22f), Ui.white(0.05f), Shader.TileMode.CLAMP)
        shine.shader = LinearGradient(b.left.toFloat(), 0f, b.right.toFloat(), 0f,
            intArrayOf(Ui.white(0f), Ui.white(0.45f), Ui.white(0f)), floatArrayOf(0.1f, 0.5f, 0.9f), Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        val b = bounds
        val rr = minOf(radius, b.height() / 2f)
        r.set(b.left + stroke / 2, b.top + stroke / 2, b.right - stroke / 2, b.bottom - stroke / 2)
        c.drawRoundRect(r, rr, rr, fill)
        c.drawRoundRect(r, rr, rr, edge)
        // Light catching the top edge.
        c.drawLine(b.left + rr, b.top + stroke, b.right - rr, b.top + stroke, shine)
    }

    override fun getOutline(outline: android.graphics.Outline) { outline.setRoundRect(bounds, minOf(radius, bounds.height() / 2f)) }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Night sky with slow-drifting blue light behind the glass. Still when animations are off. */
class Aurora(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
        duration = 28_000; repeatCount = ValueAnimator.INFINITE; interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (ValueAnimator.areAnimatorsEnabled()) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    private fun glow(c: Canvas, x: Float, y: Float, r: Float, color: Int, a: Float) {
        p.shader = RadialGradient(x, y, r, intArrayOf(Ui.alpha(color, a), Ui.alpha(color, a * 0.35f), Ui.alpha(color, 0f)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.shader = LinearGradient(0f, 0f, 0f, h, Ui.NIGHT2, Ui.NIGHT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        val s = kotlin.math.sin(t); val co = kotlin.math.cos(t)
        glow(c, w * (0.18f + 0.06f * s), w * (0.30f + 0.05f * co), w * 0.95f, Ui.BLUE, 0.34f)
        glow(c, w * (0.95f + 0.05f * co), w * (0.85f + 0.08f * s), w * 0.80f, Ui.INDIGO, 0.30f)
        glow(c, w * (0.30f - 0.05f * co), h * 0.72f, w * 0.85f, Ui.BLUE_DEEP, 0.12f)
    }
}

/** The hero: Vajra's own bubble, glowing, with a slowly turning ring. Dim until setup is done. */
class Orb(context: Context, private val ui: Ui) : View(context) {
    var ready = false
        set(v) { field = v; invalidate() }
    private val bmp: Bitmap = BitmapFactory.decodeResource(context.resources, R.drawable.vajra_bubble)
    private val img = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private var phase = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 6000; repeatCount = ValueAnimator.INFINITE; interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (ValueAnimator.areAnimatorsEnabled()) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ui.px(190))

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = ui.pxf(56f)
        val breathe = 1f + 0.05f * kotlin.math.sin(phase * Math.PI.toFloat() * 2)
        val col = if (ready) Ui.BLUE else Ui.FAINT
        // A soft bloom, not a disc: bright only near the bubble, fading well before the edge.
        val hr = r * 1.65f * breathe
        halo.shader = RadialGradient(cx, cy, hr, intArrayOf(Ui.alpha(col, 0.42f), Ui.alpha(col, 0.14f), Ui.alpha(col, 0.04f), Ui.alpha(col, 0f)),
            floatArrayOf(0.55f, 0.72f, 0.88f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, hr, halo)
        // The bubble image, clipped round.
        val m = android.graphics.Matrix().apply {
            val sc = (r * 2) / bmp.width
            setScale(sc, sc); postTranslate(cx - r, cy - r)
        }
        img.shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
        img.alpha = if (ready) 255 else 150
        c.drawCircle(cx, cy, r, img)
        // Turning ring: a bright arc chasing a faint full ring.
        ring.strokeWidth = ui.pxf(2.5f)
        ring.shader = null; ring.color = Ui.white(0.14f)
        c.drawCircle(cx, cy, r + ui.pxf(9f), ring)
        ring.shader = android.graphics.SweepGradient(cx, cy, intArrayOf(Ui.alpha(col, 0f), Ui.alpha(col, 0f), col, Ui.BLUE_HI), floatArrayOf(0f, 0.55f, 0.95f, 1f))
            .apply { setLocalMatrix(android.graphics.Matrix().apply { setRotate(phase * 360f, cx, cy) }) }
        c.drawCircle(cx, cy, r + ui.pxf(9f), ring)
    }
}

/** An iOS-style switch: a pill that fills with blue, a white thumb that slides. */
class Toggle(private val ui: Ui, on: Boolean, private val change: (Boolean) -> Unit) : View(ui.ctx) {
    var on = on
        private set
    private var pos = if (on) 1f else 0f
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ui.pxf(1f) }
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 0, 0, 0); maskFilter = BlurMaskFilter(ui.pxf(3f), BlurMaskFilter.Blur.NORMAL) }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // for the thumb's soft shadow
        isClickable = true
        setOnClickListener { flip() }
        updateDescription()
    }

    private fun updateDescription() { contentDescription = if (on) "On" else "Off" }

    fun flip() {
        on = !on
        updateDescription()
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        ValueAnimator.ofFloat(pos, if (on) 1f else 0f).apply {
            duration = 220; interpolator = DecelerateInterpolator()
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
        }.start()
        change(on)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = h / 2
        val rect = RectF(0f, 0f, w, h)
        track.shader = null
        track.color = Ui.white(0.12f)
        c.drawRoundRect(rect, r, r, track)
        if (pos > 0f) {
            track.shader = LinearGradient(0f, 0f, w, h, Ui.BLUE_HI, Ui.BLUE_DEEP, Shader.TileMode.CLAMP)
            track.alpha = (pos * 255).toInt()
            c.drawRoundRect(rect, r, r, track)
            track.alpha = 255
        }
        edge.color = Ui.white(0.14f)
        c.drawRoundRect(RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f), r, r, edge)
        val tr = r - ui.pxf(3f)
        val x = r + (w - 2 * r) * pos
        c.drawCircle(x, r + ui.pxf(1f), tr, shadow)
        c.drawCircle(x, r, tr, thumb)
    }
}

/** A segmented control on glass: the chosen option sits on a lit glass thumb that slides. */
class Segmented(private val ui: Ui, private val labels: List<String>, selected: Int, private val pick: (Int) -> Unit) : FrameLayout(ui.ctx) {
    private val thumb = View(ui.ctx).apply {
        background = GlassDrawable(ui.pxf(100f), ui.pxf(1f), fillTop = 0.20f, fillBottom = 0.12f)
    }
    private val items = LinearLayout(ui.ctx)
    private var index = selected

    init {
        background = GradientDrawable().apply { cornerRadius = ui.pxf(100f); setColor(Color.argb(90, 0, 0, 0)); setStroke(ui.px(1), Ui.white(0.08f)) }
        setPadding(ui.px(4), ui.px(4), ui.px(4), ui.px(4))
        addView(thumb, LayoutParams(0, LayoutParams.MATCH_PARENT))
        labels.forEachIndexed { i, t ->
            items.addView(ui.text(t, 13.5f, if (i == index) Ui.TEXT else Ui.SUB, ui.medium).apply {
                gravity = Gravity.CENTER; minHeight = ui.px(40); isClickable = true
                setOnClickListener { select(i) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(items, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight) / labels.size
        (thumb.layoutParams as LayoutParams).width = w
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (thumb.animation == null) thumb.translationX = ((width - paddingLeft - paddingRight) / labels.size * index).toFloat()
    }

    private fun select(i: Int) {
        if (i == index) return
        index = i
        val w = (width - paddingLeft - paddingRight) / labels.size
        thumb.animate().translationX((w * i).toFloat()).setInterpolator(OvershootInterpolator(1.2f)).setDuration(280).start()
        for (k in 0 until items.childCount) (items.getChildAt(k) as TextView).setTextColor(if (k == i) Ui.TEXT else Ui.SUB)
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        pick(i)
    }
}

/** Lays children left to right, wrapping to new lines (for chips). */
class FlowLayout(context: Context, private val gap: Int) : ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val ch = getChildAt(i)
            measureChild(ch, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + ch.measuredWidth > max) { x = 0; y += line + gap; line = 0 }
            x += ch.measuredWidth + gap; line = maxOf(line, ch.measuredHeight)
        }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), y + line + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val max = r - l - paddingLeft - paddingRight
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val ch = getChildAt(i)
            if (x > 0 && x + ch.measuredWidth > max) { x = 0; y += line + gap; line = 0 }
            ch.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + ch.measuredWidth, paddingTop + y + ch.measuredHeight)
            x += ch.measuredWidth + gap; line = maxOf(line, ch.measuredHeight)
        }
    }
}
