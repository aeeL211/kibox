package aeeL.kibox.ui

import aeeL.kibox.R
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.text.SpannableString
import android.text.Spanned
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout

/**
 * Game art that fades into [fadeTo]. Uses drawable banner_<gameId> when the app
 * ships one, otherwise a blurred enlargement of the game icon.
 */
class BannerView(context: Context) : View(context) {
    var fadeTo = context.color(R.color.background)
    var topScrim = false

    private val art = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint()
    private val fade = Paint()
    private val scrim = Paint()
    private val matrix = Matrix()
    private var bitmap: Bitmap? = null
    private var generated = false
    private var key = ""

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(game: GameCard, icon: Drawable) {
        val next = "${game.id}:${game.deviceInstalled}"
        if (next == key) return
        key = next
        val id = resources.getIdentifier(
            resourceName("banner_", game.id), "drawable", context.packageName
        )
        val shipped = if (id != 0) BitmapFactory.decodeResource(resources, id) else null
        generated = shipped == null
        bitmap = shipped ?: blurred(icon)
        invalidate()
    }

    private fun blurred(icon: Drawable): Bitmap {
        val source = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 48, 48)
        icon.draw(Canvas(source))
        val tiny = Bitmap.createScaledBitmap(source, 5, 5, true)
        return Bitmap.createScaledBitmap(tiny, 40, 40, true)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val clear = fadeTo and 0x00FFFFFF
        fade.shader = LinearGradient(
            0f, h * 0.3f, 0f, h.toFloat(), clear, fadeTo, Shader.TileMode.CLAMP
        )
        scrim.shader = LinearGradient(
            0f, 0f, 0f, h * 0.4f, clear or (0xB3 shl 24), clear, Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val b = bitmap ?: return
        val scale = maxOf(w / b.width, h / b.height)
        matrix.setScale(scale, scale)
        matrix.postTranslate((w - b.width * scale) / 2, (h - b.height * scale) / 2)
        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        canvas.drawBitmap(b, matrix, art)
        if (generated) {
            fill.color = (fadeTo and 0x00FFFFFF) or (0x59 shl 24)
            canvas.drawRect(0f, 0f, w, h, fill)
        }
        fill.color = 0x2E000000
        val line = resources.displayMetrics.density
        var y = 0f
        while (y < h) {
            canvas.drawRect(0f, y, w, y + line, fill)
            y += line * 3
        }
        canvas.drawRect(0f, 0f, w, h, fade)
        if (topScrim) canvas.drawRect(0f, 0f, w, h, scrim)
        canvas.restore()
    }
}

/** A square-block switch. Purely visual: the row around it carries the semantics. */
class TermSwitch(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Fonts.medium(context)
        textSize = context.dp(12).toFloat()
        textAlign = Paint.Align.CENTER
    }
    private var checked: Boolean? = null
    private var position = 0f
    private var animator: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun set(on: Boolean) {
        if (checked == on) return
        val first = checked == null
        checked = on
        animator?.cancel()
        val target = if (on) 1f else 0f
        if (first || !Motion.enabled(context)) {
            position = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(position, target).apply {
            duration = 120L
            addUpdateListener {
                position = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(context.dp(56), context.dp(30))
    }

    override fun onDraw(canvas: Canvas) {
        val on = checked == true
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = context.dp(4).toFloat()
        val size = h - pad * 2
        val half = context.dp(1) / 2f
        if (on) {
            paint.style = Paint.Style.FILL
            paint.color = context.color(R.color.accent_soft)
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(1).toFloat()
        paint.color = context.color(if (on) R.color.accent else R.color.text_dim)
        canvas.drawRect(half, half, w - half, h - half, paint)
        paint.style = Paint.Style.FILL
        val x = pad + position * (w - pad * 2 - size)
        canvas.drawRect(x, pad, x + size, pad + size, paint)
        val textX = if (on) pad + size / 2 else w - pad - size / 2
        canvas.drawText(
            if (on) "1" else "0", textX, h / 2 - (paint.ascent() + paint.descent()) / 2, paint
        )
    }
}

/** The K of the app icon, assembling block by block. */
private class LogoView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var time = STILL
    private var animator: ValueAnimator? = null
    private val bar = Path().apply {
        addRoundRect(RectF(100f, 92f, 192f, 420f), 18f, 18f, Path.Direction.CW)
    }
    private val upper = shape(318f, 92f, 412f, 92f, 325f, 245f, 225f, 245f)
    private val lower = shape(225f, 267f, 325f, 267f, 412f, 420f, 318f, 420f)

    private fun shape(vararg p: Float) = Path().apply {
        moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
        close()
    }

    fun start() {
        if (animator != null || !Motion.enabled(context)) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                time = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stop() {
        animator?.cancel()
        animator = null
        time = STILL
    }

    override fun onDraw(canvas: Canvas) {
        canvas.scale(width / 512f, height / 512f)
        block(canvas, bar, 0f, R.color.accent)
        block(canvas, upper, 0.1f, R.color.text)
        block(canvas, lower, 0.2f, R.color.accent)
    }

    private fun block(canvas: Canvas, path: Path, delay: Float, tint: Int) {
        val enter = ((time - delay) / 0.22f).coerceIn(0f, 1f)
        val leave = ((1f - time) / 0.12f).coerceIn(0f, 1f)
        paint.color = context.color(tint)
        paint.alpha = (255 * enter * leave).toInt()
        canvas.save()
        canvas.translate(0f, -70f * (1f - enter))
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    private companion object {
        const val STILL = 0.6f
    }
}

/** Full-screen loader. Swallows touches so nothing underneath can be tapped. */
class LoadingView(context: Context) : LinearLayout(context) {
    private val logo = LogoView(context)
    private val text = context.label().apply { gravity = Gravity.CENTER }
    private var cursor: BlinkingCursor? = null
    private var shown: String? = null
    // Toggled with the loader: ScanBar only watches its own visibility.
    private val scan = ScanBar(context).apply { visibility = INVISIBLE }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(context.color(R.color.background))
        isClickable = true
        isFocusable = true
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = GONE
        addView(logo, LayoutParams(context.dp(144), context.dp(144)))
        addView(text, context.spaced(24))
        addView(scan, LayoutParams(context.dp(220), context.dp(3)).apply {
            topMargin = context.dp(24)
        })
    }

    fun show(label: String) {
        visibility = VISIBLE
        scan.visibility = VISIBLE
        logo.start()
        if (label == shown) return
        shown = label
        cursor?.stop()
        val value = SpannableString("> $label${Glyph.CURSOR}")
        val span = BlinkSpan(context.color(R.color.accent))
        value.setSpan(span, value.length - 1, value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.text = value
        contentDescription = context.getString(R.string.loader_description, label)
        cursor = BlinkingCursor(text, span).also { it.start() }
    }

    fun hide() {
        visibility = GONE
        scan.visibility = INVISIBLE
        logo.stop()
        cursor?.stop()
        cursor = null
        shown = null
    }
}

/** Stands in for the icon of a game that is not installed. */
class InitialsDrawable(private val context: Context, private val text: String) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Fonts.medium(context)
        textAlign = Paint.Align.CENTER
    }

    override fun draw(canvas: Canvas) {
        val box = RectF(bounds)
        paint.style = Paint.Style.FILL
        paint.pathEffect = null
        paint.color = context.color(R.color.surface_hi)
        canvas.drawRect(box, paint)
        val inset = box.width() * 0.08f
        box.inset(inset, inset)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = box.width() * 0.03f
        paint.pathEffect = DashPathEffect(floatArrayOf(box.width() * 0.09f, box.width() * 0.06f), 0f)
        paint.color = context.color(R.color.accent)
        canvas.drawRoundRect(box, inset * 2, inset * 2, paint)
        paint.style = Paint.Style.FILL
        paint.pathEffect = null
        paint.textSize = box.height() * 0.36f
        canvas.drawText(
            text, box.centerX(), box.centerY() - (paint.ascent() + paint.descent()) / 2, paint
        )
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(filter: ColorFilter?) {
        paint.colorFilter = filter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
