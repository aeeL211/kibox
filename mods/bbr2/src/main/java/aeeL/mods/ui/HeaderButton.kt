/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 */

package aeeL.mods.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator

class HeaderButton : View {
    companion object {
        const val HEIGHT_DP = 36f
        const val WIDTH_DP = 40f
        private const val FRACTION_GLYPH = 0.72f

        private const val PRESS_IN_MS = 60L
        private const val PRESS_OUT_MS = 200L
        private const val MORPH_MS = 280L

        private const val MORPH_OUT_FRACTION = 0.34f
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = PixelArt.crispPaint()
    private val box = RectF()
    private val target = Rect()
    private val insetPx: Float
    private val radiusPx: Float
    private val widthPx: Int
    private val heightPx: Int
    private var glyph: Bitmap? = null
    private var cellPx = 1

    private var press = 0f
    private var pressAnimator: ValueAnimator? = null

    private var glyphAlpha = 1f
    private var glyphScale = 1f
    private var glyphTurn = 0f
    private var morphAnimator: ValueAnimator? = null

    constructor(context: Context, iconPattern: Array<String>?) : this(
        context,
        iconPattern,
        WIDTH_DP
    )

    constructor(context: Context, iconPattern: Array<String>?, widthDp: Float) : super(context) {
        widthPx = Theme.dp(context, widthDp).toInt()
        heightPx = Theme.dp(context, HEIGHT_DP).toInt()
        insetPx = Theme.dp(context, CategoryRail.INSET_DP)
        radiusPx = Theme.dp(context, Theme.RADIUS_ROW)
        paint.style = Paint.Style.FILL
        paint.color = Theme.HEADER_PRESS
        setGlyph(iconPattern)
        isClickable = true
        isFocusable = true
        Press.attach(this, this, CategoryRail.INSET_DP, CategoryRail.INSET_DP, Theme.RADIUS_ROW)
    }

    fun setGlyph(iconPattern: Array<String>?) {
        glyph = PixelArt.create(iconPattern, Theme.TITLE_TEXT, Theme.TITLE_TEXT, Theme.TITLE_TEXT)
        invalidate()
    }

    fun morph(iconPattern: Array<String>?, turnDegrees: Float) {
        val runningMorph = morphAnimator
        if (runningMorph != null) {
            runningMorph.cancel()
        }
        if (!isLaidOut || !Transition.active(context)) {
            setGlyph(iconPattern)
            resetGlyphState()
            return
        }

        val swapped = booleanArrayOf(false)
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = MORPH_MS
        animator.interpolator = LinearInterpolator()
        animator.addUpdateListener { animation ->
            val p = animation.animatedValue as Float
            if (p < MORPH_OUT_FRACTION) {
                val t = Transition.EASE_IN.getInterpolation(p / MORPH_OUT_FRACTION)
                glyphAlpha = 1f - t
                glyphScale = 1f - 0.4f * t
                glyphTurn = turnDegrees * t
            } else {
                if (!swapped[0]) {
                    swapped[0] = true
                    setGlyph(iconPattern)
                }
                val t = Transition.EASE_OUT.getInterpolation(
                    (p - MORPH_OUT_FRACTION) / (1f - MORPH_OUT_FRACTION)
                )
                glyphAlpha = t
                glyphScale = 0.6f + 0.4f * t
                glyphTurn = -turnDegrees * (1f - t)
            }
            invalidate()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                if (!swapped[0]) {
                    swapped[0] = true
                    setGlyph(iconPattern)
                }
            }

            override fun onAnimationEnd(animation: Animator) {
                resetGlyphState()
                if (morphAnimator === animation) {
                    morphAnimator = null
                }
            }
        })
        morphAnimator = animator
        animator.start()
    }

    private fun resetGlyphState() {
        glyphAlpha = 1f
        glyphScale = 1f
        glyphTurn = 0f
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(widthPx, widthMeasureSpec),
            resolveSize(heightPx, heightMeasureSpec)
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        box.set(insetPx, insetPx, w - insetPx, h - insetPx)
        cellPx = PixelArt.cell(w, h, FRACTION_GLYPH)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        animatePress(if (isPressed) 1f else 0f)
    }

    private fun animatePress(to: Float) {
        val running = pressAnimator
        if (running != null) {
            running.cancel()
            pressAnimator = null
        }
        if (press == to) {
            return
        }
        if (!isLaidOut || !Transition.active(context)) {
            press = to
            invalidate()
            return
        }
        val incoming = to > press
        val animator = ValueAnimator.ofFloat(press, to)
        animator.duration = if (incoming) PRESS_IN_MS else PRESS_OUT_MS
        animator.interpolator = if (incoming) Transition.EASE_OUT else Transition.STANDARD
        animator.addUpdateListener { animation ->
            press = animation.animatedValue as Float
            invalidate()
        }
        pressAnimator = animator
        animator.start()
    }

    override fun onDetachedFromWindow() {
        val runningPress = pressAnimator
        if (runningPress != null) {
            runningPress.cancel()
        }
        val runningMorph = morphAnimator
        if (runningMorph != null) {
            runningMorph.cancel()
        }
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (press > 0f) {
            paint.color = Theme.HEADER_PRESS
            paint.alpha = Math.round(255f * press)
            canvas.drawRoundRect(box, radiusPx, radiusPx, paint)
        }
        if (glyphAlpha <= 0f) {
            return
        }
        glyphPaint.alpha = Math.round(255f * glyphAlpha)
        if (glyphScale == 1f && glyphTurn == 0f) {
            PixelArt.image(canvas, glyph, glyphPaint, target, width, height, cellPx)
            return
        }
        val cx = width / 2f
        val cy = height / 2f
        val save = canvas.save()
        canvas.scale(glyphScale, glyphScale, cx, cy)
        canvas.rotate(glyphTurn, cx, cy)
        PixelArt.image(canvas, glyph, glyphPaint, target, width, height, cellPx)
        canvas.restoreToCount(save)
    }
}
