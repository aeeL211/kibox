package aeeL.kibox.ui

import aeeL.kibox.R
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.provider.Settings
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat

/*
 * Terminal look-and-feel building blocks for the launcher screen. Presentation
 * only: nothing in here knows about the container or the game.
 */

/** Symbols used as status markers. Every one of them is in the bundled font. */
object Glyph {
    const val OK = "\u25CF" // ●
    const val WARN = "!"
    const val ERR = "\u2717" // ✗
    const val CURSOR = "\u2588" // █
    val SPINNER = listOf("\u2598", "\u259D", "\u2597", "\u2596") // ▘ ▝ ▗ ▖
}

/** The one typeface of the app (JetBrains Mono, subset). */
object Fonts {

    fun regular(context: Context): Typeface = load(context, R.font.jetbrains_mono_regular)

    fun medium(context: Context): Typeface = load(context, R.font.jetbrains_mono_medium)

    private fun load(context: Context, id: Int): Typeface = try {
        ResourcesCompat.getFont(context, id) ?: Typeface.MONOSPACE
    } catch (t: Throwable) {
        Typeface.MONOSPACE
    }
}

object Motion {
    /** False when the user switched system animations off. */
    fun enabled(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) != 0f
    }
}

/** Cycles a few glyphs inside a TextView. Holds the first frame when motion is off. */
class GlyphSpinner(
    private val target: TextView,
    private val frames: List<String> = Glyph.SPINNER,
    private val intervalMs: Long = 110L
) {
    private var index = 0
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) {
                return
            }
            index = (index + 1) % frames.size
            target.text = frames[index]
            target.postDelayed(this, intervalMs)
        }
    }

    fun start() {
        if (running) {
            return
        }
        running = true
        index = 0
        target.text = frames[0]
        if (Motion.enabled(target.context)) {
            target.postDelayed(tick, intervalMs)
        }
    }

    fun stop() {
        running = false
        target.removeCallbacks(tick)
    }
}

/**
 * Draws a block cursor that can be hidden without touching the text. Changing
 * the paint color and invalidating is enough, so screen readers see no update.
 */
class BlinkSpan(private val color: Int) : CharacterStyle() {

    var visible = true

    override fun updateDrawState(paint: TextPaint) {
        paint.color = if (visible) color else Color.TRANSPARENT
    }
}

/** Blinks a [BlinkSpan] that lives inside [view]'s text. */
class BlinkingCursor(
    private val view: TextView,
    private val span: BlinkSpan,
    private val periodMs: Long = 530L
) {
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) {
                return
            }
            span.visible = !span.visible
            view.invalidate()
            view.postDelayed(this, periodMs)
        }
    }

    fun start() {
        if (running) {
            return
        }
        running = true
        span.visible = true
        view.invalidate()
        if (Motion.enabled(view.context)) {
            view.postDelayed(tick, periodMs)
        }
    }

    /** Leaves the cursor visible and steady. */
    fun stop() {
        running = false
        view.removeCallbacks(tick)
        span.visible = true
        view.invalidate()
    }
}

/**
 * Indeterminate progress as a 2dp hairline: a short accent segment sliding
 * over the border-colored track. Static when system animations are off.
 */
class ScanBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    View(context, attrs) {

    private val track = Paint().apply { color = ContextCompat.getColor(context, R.color.border) }
    private val head = Paint().apply { color = ContextCompat.getColor(context, R.color.accent) }
    private var progress = 0.36f
    private var animator: ValueAnimator? = null

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, track)
        val length = w * SEGMENT
        val x = -length + (w + length) * progress
        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        canvas.drawRect(x, 0f, x + length, h, head)
        canvas.restore()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sync()
    }

    override fun onDetachedFromWindow() {
        stopAnimating()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        sync()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        sync()
    }

    private fun sync() {
        if (isAttachedToWindow && visibility == VISIBLE && windowVisibility == VISIBLE) {
            startAnimating()
        } else {
            stopAnimating()
        }
    }

    private fun startAnimating() {
        if (animator?.isRunning == true) {
            return
        }
        if (!Motion.enabled(context)) {
            progress = 0.36f
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1300L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopAnimating() {
        animator?.cancel()
        animator = null
    }

    private companion object {
        const val SEGMENT = 0.28f
    }
}
