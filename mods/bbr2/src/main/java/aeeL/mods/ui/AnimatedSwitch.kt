/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 */

package aeeL.mods.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.CompoundButton

class AnimatedSwitch(context: Context) : CompoundButton(context) {
    companion object {
        private val DURATION = Transition.DURATION_ENTER.toFloat()
        private val DURATION_PRESS = Transition.DURATION_PRESS_DOWN.toFloat() + 10f
        private const val LIMIT_FRAME_MS = 20f
        private const val DELAY_NOTIFY_MS = 50L

        private const val PILL_WIDTH_DP = 52f
        private const val PILL_HEIGHT_DP = 26f
        private const val LINE_DP = 3f
        private const val PRESS_STRETCH_DP = 4f
        private const val TARGET_HEIGHT_DP = Theme.TARGET_DP
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val bounce = OvershootInterpolator(0.9f)
    private val brake = DecelerateInterpolator()

    private var position = 0f

    private var press = 0f
    private var pressTarget = 0f

    private var drag = false
    private var dragInitial = 0f
    private var dragTarget = 0f
    private var dragProgress = 0f
    private var dragDuration = 0f
    private var dragBounce = false

    private var running = false
    private var lastMs = 0L

    private val pillWidthPx: Float
    private val pillHeightPx: Float
    private val linePx: Float
    private val stretchPx: Float
    private val targetHeightPx: Int

    private var listener: CompoundButton.OnCheckedChangeListener? = null
    private var lastNotified = false

    private val notifyChange = Runnable {
        val now = isChecked
        if (now == lastNotified) {
            return@Runnable
        }
        lastNotified = now
        val callback = listener
        if (callback != null) {
            callback.onCheckedChanged(this@AnimatedSwitch, now)
        }
    }

    /* Not a ValueAnimator: it must survive animator scale 0 and a busy main thread. */
    private val frame = object : Runnable {
        override fun run() {
            if (!running) {
                return
            }
            if (advance()) {
                postOnAnimation(this)
            } else {
                running = false
            }
        }
    }

    init {
        pillWidthPx = Theme.dp(context, PILL_WIDTH_DP)
        pillHeightPx = Theme.dp(context, PILL_HEIGHT_DP)
        linePx = Theme.dp(context, LINE_DP)
        stretchPx = Theme.dp(context, PRESS_STRETCH_DP)
        targetHeightPx = Theme.dp(context, TARGET_HEIGHT_DP).toInt()
        background = null
        setButtonDrawable(null)
        setPadding(0, 0, 0, 0)
        isClickable = true
        isFocusable = true
        position = if (isChecked) 1f else 0f
    }

    override fun setOnCheckedChangeListener(listener: CompoundButton.OnCheckedChangeListener?) {
        this.listener = listener
        lastNotified = isChecked
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(pillWidthPx.toInt(), widthMeasureSpec),
            resolveSize(targetHeightPx, heightMeasureSpec)
        )
    }

    override fun setChecked(checked: Boolean) {
        super.setChecked(checked)

        val target = if (checked) 1f else 0f
        val visible = isLaidOut && isShown
        if (!visible) {
            stopAnimation()
            position = target
            invalidate()
            return
        }

        if (if (drag) dragTarget != target else position != target) {
            startDrag(target)
        }

        removeCallbacks(notifyChange)
        postDelayed(notifyChange, DELAY_NOTIFY_MS)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        pressTarget = if (hasPressedState()) 1f else 0f
        if (isLaidOut && press != pressTarget) {
            startFrame()
        }
        invalidate()
    }

    private fun hasPressedState(): Boolean {
        for (state in drawableState) {
            if (state == android.R.attr.state_pressed) {
                return true
            }
        }
        return false
    }

    private fun startDrag(target: Float) {
        val distance = Math.abs(target - position)
        dragInitial = position
        dragTarget = target
        dragProgress = 0f
        dragDuration = DURATION * Math.max(0.45f, distance)
        dragBounce = distance > 0.6f
        drag = true
        startFrame()
    }

    private fun startFrame() {
        if (!running) {
            running = true
            lastMs = SystemClock.uptimeMillis()
            postOnAnimation(frame)
        }
        invalidate()
    }

    private fun advance(): Boolean {
        val now = SystemClock.uptimeMillis()
        val dt = Math.min((now - lastMs).toFloat(), LIMIT_FRAME_MS)
        lastMs = now
        var needsFrame = false

        if (drag) {
            dragProgress += dt / dragDuration
            if (dragProgress >= 1f) {
                position = dragTarget
                drag = false
            } else {
                val t = if (dragBounce) {
                    bounce.getInterpolation(dragProgress)
                } else {
                    brake.getInterpolation(dragProgress)
                }
                position = dragInitial + (dragTarget - dragInitial) * t
                needsFrame = true
            }
        }

        if (press != pressTarget) {
            val step = dt / DURATION_PRESS
            press = if (press < pressTarget) {
                Math.min(pressTarget, press + step)
            } else {
                Math.max(pressTarget, press - step)
            }
            if (press != pressTarget) {
                needsFrame = true
            }
        }
        invalidate()
        return needsFrame
    }

    private fun stopAnimation() {
        removeCallbacks(frame)
        drag = false
        running = false
        press = 0f
        pressTarget = 0f
        position = if (isChecked) 1f else 0f
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        stopAnimation()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(notifyChange)
        notifyChange.run()
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val f = position.coerceIn(0f, 1f)
        val half = pillHeightPx * (0.72f - 0.06f * press)
        val cx = width / 2f
        val cy = height / 2f
        fun box(grow: Float, color: Int) {
            rect.set(cx - half - grow, cy - half - grow, cx + half + grow, cy + half + grow)
            paint.color = color
            canvas.drawRoundRect(rect, linePx * 3f, linePx * 3f, paint)
        }
        paint.style = Paint.Style.FILL
        box(linePx * 2f, Theme.OUTLINE)
        box(linePx, Theme.STROKE_CONTROL)
        box(-linePx / 2f, Theme.mix(Theme.SWITCH_OFF_TRACK, Theme.ICON_BOX, f))
        if (f > 0f) {
            val k = half * 0.52f * f
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            for (inner in 0..1) {
                paint.color = if (inner == 0) 0xFFB3200E.toInt() else Theme.ACTIVE_BORDER
                paint.strokeWidth = half * (if (inner == 0) 0.46f else 0.28f)
                canvas.drawLine(cx - k, cy - k, cx + k, cy + k, paint)
                canvas.drawLine(cx + k, cy - k, cx - k, cy + k, paint)
            }
            paint.style = Paint.Style.FILL
        }
    }
}
