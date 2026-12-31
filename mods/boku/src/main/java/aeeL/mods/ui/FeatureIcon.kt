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
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View

class FeatureIcon(context: Context, iconPattern: Array<String>?, roundedLeft: Boolean) :
    View(context) {
    companion object {
        const val WIDTH_DP = 48

        private const val FRACTION_PATTERN = 0.70f
    }

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = PixelArt.crispPaint()
    private val boxPath = Path()
    private val boxArea = RectF()
    private val target = Rect()
    private val cornerRadii = FloatArray(8)
    private val bitmap: Bitmap?
    private var cellPx = 1

    private var glyphRotation = 0f
    private var spinAnimator: ValueAnimator? = null

    init {
        bitmap = PixelArt.defaultPattern(iconPattern)
        boxPaint.style = Paint.Style.FILL

        val radius = Theme.dp(context, Theme.RADIUS_ROW)
        val right = if (roundedLeft) 0f else radius
        cornerRadii[0] = radius
        cornerRadii[1] = radius
        cornerRadii[2] = right
        cornerRadii[3] = right
        cornerRadii[4] = right
        cornerRadii[5] = right
        cornerRadii[6] = radius
        cornerRadii[7] = radius
    }

    fun spin() {
        val running = spinAnimator
        if (running != null) {
            running.cancel()
        }
        glyphRotation = 0f
        if (!isLaidOut || !Transition.active(context)) {
            invalidate()
            return
        }
        val animator = ValueAnimator.ofFloat(0f, 360f)
        spinAnimator = animator
        animator.duration = Transition.DURATION_SPIN
        animator.interpolator = Transition.STANDARD
        animator.addUpdateListener { animation ->
            glyphRotation = animation.animatedValue as Float
            invalidate()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                glyphRotation = 0f
                invalidate()
            }
        })
        animator.start()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val side = Theme.dp(context, WIDTH_DP.toFloat()).toInt()
        setMeasuredDimension(
            resolveSize(side, widthMeasureSpec),
            resolveSize(side, heightMeasureSpec)
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        boxArea.set(0f, 0f, w.toFloat(), h.toFloat())
        boxPath.reset()
        boxPath.addRoundRect(boxArea, cornerRadii, Path.Direction.CW)
        cellPx = PixelArt.cell(w, h, FRACTION_PATTERN)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        boxPaint.color = if (isPressed) Theme.TRACK else Theme.ICON_BOX
        canvas.drawPath(boxPath, boxPaint)
        if (glyphRotation == 0f) {
            PixelArt.image(canvas, bitmap, glyphPaint, target, width, height, cellPx)
            return
        }
        val save = canvas.save()
        canvas.rotate(glyphRotation, width / 2f, height / 2f)
        PixelArt.image(canvas, bitmap, glyphPaint, target, width, height, cellPx)
        canvas.restoreToCount(save)
    }
}
