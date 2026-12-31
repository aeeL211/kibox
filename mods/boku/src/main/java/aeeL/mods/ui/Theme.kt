/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 */

package aeeL.mods.ui

import aeeL.mods.util.Log
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

object Theme {
    @JvmField
    val HEADER: Int = 0xFF996C34.toInt()

    @JvmField
    val BODY: Int = 0xFFFACA82.toInt()

    @JvmField
    val ROW: Int = 0xFFDCB983.toInt()

    @JvmField
    val ICON_BOX: Int = 0xFF81521D.toInt()

    @JvmField
    val TITLE_TEXT: Int = 0xFFEABD7B.toInt()

    @JvmField
    val TEXT: Int = 0xFF2B1A08.toInt()

    @JvmField
    val STROKE_CONTROL: Int = 0xFFB28950.toInt()

    @JvmField
    val SWITCH_ON_TRACK: Int = 0xFFF8B551.toInt()

    @JvmField
    val SWITCH_ON_KNOB: Int = 0xFFFFF799.toInt()

    @JvmField
    val SWITCH_OFF_TRACK: Int = 0xFFB28950.toInt()

    @JvmField
    val SWITCH_OFF_KNOB: Int = 0xFFCEA972.toInt()

    @JvmField
    val TAN: Int = 0xFFC9A56F.toInt()

    @JvmField
    val TRACK: Int = 0xFF936832.toInt()

    @JvmField
    val ACTIVE_BORDER: Int = 0xFFF6F6F6.toInt()

    @JvmField
    val BUTTON_FILL: Int = 0xFFCEA972.toInt()

    @JvmField
    val BUTTON_FILL_PRESS: Int = 0xFFB68F55.toInt()

    @JvmField
    val STRIP_TEXT: Int = 0xFFE3E3E3.toInt()

    @JvmField
    val BODY_SHADOW: Int = 0x66C27A24

    @JvmField
    val ROW_PRESS: Int = 0xFFC8A265.toInt()

    @JvmField
    val HEADER_PRESS: Int = 0xFF7F5A28.toInt()

    @JvmField
    val ICON_LIGHT: Int = 0xFFCCAA77.toInt()

    @JvmField
    val ICON_MID: Int = 0xFFBB8855.toInt()

    @JvmField
    val ICON_DARK: Int = 0xFF996633.toInt()

    @JvmField
    val BUTTON_BORDER: Int = 0xFFDCB983.toInt()

    @JvmField
    val FOOTER: Int = HEADER

    @JvmField
    val MUTED: Int = ICON_BOX

    @JvmField
    val ACCENT: Int = TITLE_TEXT

    const val RADIUS_PANEL = 3f
    const val RADIUS_ROW = 5f
    const val RADIUS_THUMB = 3f

    const val BOLD_CONTROL = 3f
    const val BOLD_FOCUS = 3f

    const val RADIUS_BUTTON = RADIUS_PANEL + BOLD_CONTROL / 2f
    const val RADIUS_SMALL = RADIUS_PANEL + 0.5f

    const val FRAME_DP = 3f
    const val FRAME_SIDE_DP = 3f

    const val SECTION_SP = 18f
    const val ROW_SP = 16f
    const val DESC_SP = 14f

    const val TARGET_DP = 48f

    const val SLIDER_HEIGHT_DP = 32f

    const val SLIDER_PAD_DP = 6f
    private const val SLIDER_INSET_DP = 14f
    private const val SLIDER_THUMB_WIDTH_DP = 12f
    private const val SLIDER_THUMB_HEIGHT_DP = 28f
    private const val SLIDER_THUMB_GROW_DP = 2f
    private const val WAVE_RADIUS_DP = 3f
    private const val WAVE_SPACING_DP = 8f
    private const val SHADOW_WIDTH_DP = 14f

    private const val PRESS_IN_FADE_MS = 0
    private const val PRESS_OUT_FADE_MS = 160
    private const val CHECK_FADE_MS = 120

    private const val FONT_ASSET_PATH = "fonts/itim.ttf"
    private var cachedFont: Typeface? = null
    private var fontFile: File? = null

    /** Points the font loader at the extracted mod package's assets directory. */
    @JvmStatic
    fun setAssetDirectory(directory: File) {
        fontFile = File(directory, FONT_ASSET_PATH)
        cachedFont = null
    }

    @JvmStatic
    fun font(context: Context): Typeface? {
        if (cachedFont == null) {
            try {
                val file = fontFile
                cachedFont = if (file != null && file.isFile) {
                    Typeface.createFromFile(file)
                } else {
                    Typeface.createFromAsset(
                        context.applicationContext.assets,
                        FONT_ASSET_PATH
                    )
                }
            } catch (t: Throwable) {
                Log.d("Theme", "Failed to load font", t)
                cachedFont = Typeface.DEFAULT
            }
        }
        return cachedFont
    }

    @JvmStatic
    fun applyFont(view: View?) {
        if (view == null) {
            return
        }

        if (view is TextView) {
            view.typeface = font(view.context)
            view.paintFlags = view.paintFlags and Paint.FAKE_BOLD_TEXT_FLAG.inv()
            if (view !is EditText) {
                removeBoldSpans(view)
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                applyFont(view.getChildAt(i))
            }
        }
    }

    private fun removeBoldSpans(textView: TextView) {
        val content = textView.text
        if (content !is Spanned) {
            return
        }

        val old = content.getSpans(0, content.length, StyleSpan::class.java)
        var hasBold = false
        for (span in old) {
            if ((span.style and Typeface.BOLD) != 0) {
                hasBold = true
                break
            }
        }
        if (!hasBold) {
            return
        }

        val fresh = SpannableStringBuilder(content)
        for (span in fresh.getSpans(0, fresh.length, StyleSpan::class.java)) {
            if ((span.style and Typeface.BOLD) != 0) {
                fresh.removeSpan(span)
            }
        }
        textView.text = fresh
    }

    @JvmStatic
    fun createText(context: Context, content: CharSequence, sizeSp: Float, color: Int): TextView {
        val textView = TextView(context)
        textView.text = content
        textView.setTextSize(sizeSp)
        textView.setTextColor(color)
        textView.typeface = font(context)
        return textView
    }

    @JvmStatic
    fun dp(context: Context, value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value,
        context.resources.displayMetrics
    )

    private const val GAMMA = 2.2

    @JvmStatic
    fun mix(from: Int, to: Int, f: Float): Int {
        if (f <= 0f) {
            return from
        }
        if (f >= 1f) {
            return to
        }
        val a0 = from ushr 24
        val a = Math.round(a0 + ((to ushr 24) - a0) * f)
        val r = channel((from shr 16) and 0xFF, (to shr 16) and 0xFF, f)
        val g = channel((from shr 8) and 0xFF, (to shr 8) and 0xFF, f)
        val b = channel(from and 0xFF, to and 0xFF, f)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun channel(from: Int, to: Int, f: Float): Int {
        val d = Math.pow(from / 255.0, GAMMA)
        val k = Math.pow(to / 255.0, GAMMA)
        val v = d + (k - d) * f
        return Math.round(Math.pow(v, 1.0 / GAMMA) * 255.0).toInt()
    }

    private fun roundedBox(
        color: Int,
        radiusDp: Float,
        boldDp: Float,
        lineColor: Int,
        context: Context
    ): GradientDrawable {
        val drawable = GradientDrawable()
        drawable.setColor(color)
        drawable.setCornerRadius(dp(context, radiusDp))
        if (boldDp > 0f) {
            drawable.setStroke(Math.max(1, dp(context, boldDp).toInt()), lineColor)
        }
        return drawable
    }

    private fun pressState(normal: Drawable, pressed: Drawable): Drawable {
        val drawable = StateListDrawable()
        drawable.addState(intArrayOf(android.R.attr.state_pressed), pressed)
        drawable.addState(IntArray(0), normal)
        drawable.setEnterFadeDuration(PRESS_IN_FADE_MS)
        drawable.setExitFadeDuration(PRESS_OUT_FADE_MS)
        return drawable
    }

    @JvmStatic
    fun panel(context: Context): Drawable = WoodFrame(context)

    @JvmStatic
    fun header(context: Context): Drawable {
        val drawable = GradientDrawable()
        drawable.setColor(HEADER)
        val r = dp(context, RADIUS_PANEL)
        drawable.setCornerRadii(floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f))
        return drawable
    }

    @JvmStatic
    fun footer(context: Context): Drawable {
        val drawable = GradientDrawable()
        drawable.setColor(FOOTER)
        val r = dp(context, RADIUS_PANEL)
        drawable.setCornerRadii(floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r))
        return drawable
    }

    @JvmStatic
    fun body(context: Context): Drawable = BodyDrawable(context)

    @JvmStatic
    fun sectionHeader(context: Context): Drawable =
        roundedBox(HEADER, RADIUS_ROW, 0f, HEADER, context)

    @JvmStatic
    fun sectionHeaderPress(context: Context): Drawable = pressState(
        sectionHeader(context),
        roundedBox(HEADER_PRESS, RADIUS_ROW, 0f, HEADER_PRESS, context)
    )

    @JvmStatic
    fun sectionBody(context: Context): Drawable {
        val drawable = GradientDrawable()
        drawable.setColor(0x00000000)
        return drawable
    }

    @JvmStatic
    fun createRow(context: Context): Drawable = rowPress(context)

    @JvmStatic
    fun mainButton(context: Context): Drawable = pressState(
        activeButton(context),
        roundedBox(TRACK, RADIUS_PANEL, BOLD_FOCUS, ACTIVE_BORDER, context)
    )

    @JvmStatic
    fun dialogInput(context: Context): Drawable =
        roundedBox(ROW, RADIUS_ROW, 1f, STROKE_CONTROL, context)

    @JvmStatic
    fun card(context: Context): Drawable = rowPress(context)

    @JvmStatic
    fun cardSelected(context: Context): Drawable {
        val r = RADIUS_ROW - BOLD_FOCUS / 2f
        return pressState(
            roundedBox(ROW, r, BOLD_FOCUS, ACTIVE_BORDER, context),
            roundedBox(ROW_PRESS, r, BOLD_FOCUS, ACTIVE_BORDER, context)
        )
    }

    @JvmStatic
    fun button(context: Context): Drawable =
        roundedBox(ICON_BOX, RADIUS_PANEL, BOLD_CONTROL, BUTTON_BORDER, context)

    @JvmStatic
    fun activeButton(context: Context): Drawable =
        roundedBox(ICON_BOX, RADIUS_PANEL, BOLD_FOCUS, ACTIVE_BORDER, context)

    @JvmStatic
    fun tanButton(context: Context): Drawable = pressState(
        roundedBox(BUTTON_FILL, RADIUS_ROW, 0f, BUTTON_FILL, context),
        roundedBox(BUTTON_FILL_PRESS, RADIUS_ROW, 0f, BUTTON_FILL_PRESS, context)
    )

    @JvmStatic
    fun tanButtonActive(context: Context): Drawable {
        val r = RADIUS_ROW - BOLD_FOCUS / 2f
        return pressState(
            roundedBox(BUTTON_FILL, r, BOLD_FOCUS, ACTIVE_BORDER, context),
            roundedBox(BUTTON_FILL_PRESS, r, BOLD_FOCUS, ACTIVE_BORDER, context)
        )
    }

    @JvmStatic
    fun ring(context: Context): Drawable = ring(context, RADIUS_ROW)

    @JvmStatic
    fun ring(context: Context, radiusDp: Float): Drawable {
        val drawable = GradientDrawable()
        drawable.setColor(0x00000000)
        drawable.setCornerRadius(dp(context, Math.max(0f, radiusDp - BOLD_FOCUS / 2f)))
        drawable.setStroke(Math.max(1, dp(context, BOLD_FOCUS).toInt()), ACTIVE_BORDER)
        return drawable
    }

    @JvmStatic
    fun createSmallButton(context: Context): Drawable = createSmallButton(context, 0f)

    @JvmStatic
    fun createSmallButton(context: Context, insetVertDp: Float): Drawable {
        val drawable = pressState(
            roundedBox(BUTTON_FILL, RADIUS_PANEL, 1f, BUTTON_BORDER, context),
            roundedBox(BUTTON_FILL_PRESS, RADIUS_PANEL, 1f, BUTTON_BORDER, context)
        )
        if (insetVertDp <= 0f) {
            return drawable
        }
        val v = dp(context, insetVertDp).toInt()
        return InsetDrawable(drawable, 0, v, 0, v)
    }

    @JvmStatic
    fun pressButton(context: Context): Drawable = pressState(
        button(context),
        roundedBox(TRACK, RADIUS_PANEL, BOLD_CONTROL, BUTTON_BORDER, context)
    )

    @JvmStatic
    fun rowPress(context: Context): Drawable = pressState(
        roundedBox(ROW, RADIUS_ROW, 0f, ROW, context),
        roundedBox(ROW_PRESS, RADIUS_ROW, 0f, ROW_PRESS, context)
    )

    @JvmStatic
    fun scrollbarStyle(context: Context, scrollView: ScrollView) {
        scrollView.setVerticalScrollBarEnabled(true)
        scrollView.setScrollBarSize(dp(context, 3f).toInt())
        if (Build.VERSION.SDK_INT >= 29) {
            scrollView.setVerticalScrollbarThumbDrawable(
                roundedBox(TRACK, 2f, 0f, TRACK, context)
            )
        }
    }

    @JvmStatic
    fun badge(context: Context, color: Int): Drawable =
        roundedBox(color, RADIUS_PANEL, 0f, color, context)

    @JvmStatic
    fun seekbarProgress(context: Context): Drawable {
        val track = roundedBox(TAN, 1f, 0f, TAN, context)
        val content = roundedBox(TRACK, 1f, 0f, TRACK, context)
        val clip = ClipDrawable(content, Gravity.LEFT, ClipDrawable.HORIZONTAL)

        val layers = LayerDrawable(arrayOf<Drawable>(track, clip))
        val inset = dp(context, SLIDER_INSET_DP).toInt()
        layers.setLayerInset(0, 0, inset, 0, inset)
        layers.setLayerInset(1, 0, inset, 0, inset)
        return layers
    }

    @JvmStatic
    fun seekbarThumb(context: Context): Drawable {
        val normal = roundedBox(TRACK, RADIUS_THUMB, 0f, TRACK, context)
        normal.setSize(
            dp(context, SLIDER_THUMB_WIDTH_DP).toInt(),
            dp(context, SLIDER_THUMB_HEIGHT_DP).toInt()
        )
        val held = roundedBox(ICON_BOX, RADIUS_THUMB, 0f, ICON_BOX, context)
        held.setSize(
            dp(context, SLIDER_THUMB_WIDTH_DP + SLIDER_THUMB_GROW_DP).toInt(),
            dp(context, SLIDER_THUMB_HEIGHT_DP + SLIDER_THUMB_GROW_DP).toInt()
        )
        return pressState(normal, held)
    }

    @JvmStatic
    fun radio(context: Context): Drawable = marker(context, GradientDrawable.OVAL, 26f, 8f)

    @JvmStatic
    fun check(context: Context): Drawable = marker(context, GradientDrawable.RECTANGLE, 24f, 10f)

    private fun marker(context: Context, kind: Int, sizeDp: Float, markDp: Float): Drawable {
        fun shape(fill: Int, size: Float, stroke: Float) = GradientDrawable().apply {
            setShape(kind)
            setColor(fill)
            if (kind == GradientDrawable.RECTANGLE) setCornerRadius(dp(context, 4f))
            if (stroke > 0f) setStroke(Math.max(1, dp(context, stroke).toInt()), STROKE_CONTROL)
            val px = dp(context, size).toInt()
            setSize(px, px)
        }

        val checked = LayerDrawable(
            arrayOf<Drawable>(shape(SWITCH_ON_TRACK, sizeDp, 3f), shape(TRACK, markDp, 0f))
        )
        val inset = dp(context, (sizeDp - markDp) / 2f).toInt()
        checked.setLayerInset(1, inset, inset, inset, inset)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), checked)
            addState(intArrayOf(android.R.attr.state_pressed), shape(ROW_PRESS, sizeDp, 3f))
            addState(IntArray(0), shape(ROW, sizeDp, 3f))
            setEnterFadeDuration(CHECK_FADE_MS)
            setExitFadeDuration(CHECK_FADE_MS)
        }
    }

    private class BodyDrawable(context: Context) : Drawable() {
        private val fill = Paint()
        private val shade = Paint()
        private val widthPx: Float
        private var leftShader: Shader? = null
        private var rightShader: Shader? = null

        init {
            fill.color = BODY
            widthPx = dp(context, SHADOW_WIDTH_DP)
        }

        override fun onBoundsChange(bounds: Rect) {
            val w = Math.min(widthPx, bounds.width() / 2f)
            leftShader = LinearGradient(
                bounds.left.toFloat(),
                0f,
                bounds.left + w,
                0f,
                BODY_SHADOW,
                0x00000000,
                Shader.TileMode.CLAMP
            )
            rightShader = LinearGradient(
                bounds.right - w,
                0f,
                bounds.right.toFloat(),
                0f,
                0x00000000,
                BODY_SHADOW,
                Shader.TileMode.CLAMP
            )
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) {
                return
            }
            canvas.drawRect(b, fill)
            val w = Math.min(widthPx, b.width() / 2f)
            shade.shader = leftShader
            canvas.drawRect(
                b.left.toFloat(),
                b.top.toFloat(),
                b.left + w,
                b.bottom.toFloat(),
                shade
            )
            shade.shader = rightShader
            canvas.drawRect(
                b.right - w,
                b.top.toFloat(),
                b.right.toFloat(),
                b.bottom.toFloat(),
                shade
            )
        }

        override fun setAlpha(alpha: Int) {
            fill.alpha = alpha
            shade.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fill.colorFilter = colorFilter
            shade.colorFilter = colorFilter
            invalidateSelf()
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    class WavyEdge(context: Context, bumpColor: Int, hangsFromTop: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bumpRadius: Float
        private val spacing: Float
        private val hangsFromTop: Boolean

        init {
            this.hangsFromTop = hangsFromTop
            bumpRadius = dp(context, WAVE_RADIUS_DP)
            spacing = dp(context, WAVE_SPACING_DP)
            paint.style = Paint.Style.FILL
            paint.color = bumpColor
        }

        override fun onDraw(canvas: Canvas) {
            val width = width.toFloat()
            val height = height.toFloat()
            val radius = Math.min(height, bumpRadius)
            val centerY = if (hangsFromTop) 0f else height
            var x = spacing / 2f
            while (x < width + spacing) {
                canvas.drawCircle(x, centerY, radius, paint)
                x += spacing
            }
        }
    }

    class FoldArrow private constructor(
        context: Context,
        direction: Int,
        glyphColor: Int,
        sizeDp: Int
    ) : View(context) {
        companion object {
            const val DIRECTION_RIGHT = 2
            const val DIRECTION_DOWN = 3

            @JvmStatic
            fun create(context: Context, direction: Int, glyphColor: Int, sizeDp: Int): FoldArrow =
                FoldArrow(context, direction, glyphColor, sizeDp)
        }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val sidePx: Int = dp(context, sizeDp.toFloat()).toInt()
        private var direction: Int

        init {
            this.direction = direction
            paint.style = Paint.Style.FILL
            paint.color = glyphColor
            rotation = if (direction == DIRECTION_DOWN) 90f else 0f
        }

        fun setDirection(direction: Int) {
            if (this.direction == direction) {
                return
            }
            this.direction = direction
            val target = if (direction == DIRECTION_DOWN) 90f else 0f
            animate().cancel()
            if (!isLaidOut || !Transition.active(context)) {
                rotation = target
                return
            }
            animate().rotation(target).setStartDelay(0L).setDuration(Transition.FOLD_MIN_MS)
                .setInterpolator(Transition.STANDARD).start()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(
                resolveSize(sidePx, widthMeasureSpec),
                resolveSize(sidePx, heightMeasureSpec)
            )
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val cx = w / 2f
            val cy = h / 2f
            val s = Math.min(w, h).toFloat()
            path.reset()
            path.moveTo(cx - s * 0.16f, cy - s * 0.24f)
            path.lineTo(cx + s * 0.22f, cy)
            path.lineTo(cx - s * 0.16f, cy + s * 0.24f)
            path.close()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawPath(path, paint)
        }
    }
}
