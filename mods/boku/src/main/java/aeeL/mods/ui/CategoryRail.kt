/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 */

package aeeL.mods.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.util.ArrayList

class CategoryRail(context: Context) : View(context) {
    companion object {
        const val WIDTH_DP = 36

        const val CELL_DP = 38f

        const val INSET_DP = 3f
        private const val FRACTION_GLYPH = 0.72f
        private const val LETTER_DP = 16f

        private const val LEAD_MS = 40f
        private const val LAG_MS = 90f
        private const val LIFT_SCALE = 0.16f

        private const val STRETCH_MAX_CELLS = 1.6f

        private fun letterOf(name: String?): String {
            if (name != null) {
                for (i in 0 until name.length) {
                    val c = name[i]
                    if (Character.isLetterOrDigit(c)) {
                        return Character.toUpperCase(c).toString()
                    }
                }
            }
            return "?"
        }
    }

    interface Listener {
        fun onSelect(index: Int)

        fun onLongPress(index: Int)
    }

    private class Tab(name: String, pattern: Array<String>?) {
        val name: String = name
        val letter: String = letterOf(name)

        val idle: Bitmap? = if (pattern == null) {
            null
        } else {
            PixelArt.create(pattern, Theme.TITLE_TEXT, Theme.ICON_LIGHT, Theme.ICON_BOX)
        }

        val active: Bitmap? = if (pattern == null) null else PixelArt.defaultPattern(pattern)
    }

    private val tabs: MutableList<Tab> = ArrayList<Tab>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = PixelArt.crispPaint()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val target = Rect()
    private val scrollTarget = Rect()

    private val widthPx: Int
    private val cellPx: Int
    private val insetPx: Int
    private val radiusPx: Float
    private val glyphCell: Int
    private val slop: Int

    private var listener: Listener? = null
    private var selected = 0
    private var pressed = -1
    private var downY = 0f
    private var longFired = false

    private var indicatorTop = 0f
    private var indicatorBottom = 0f
    private var indicatorReady = false
    private var dragging = false
    private var fingerY = 0f
    private var lift = 0f
    private var running = false
    private var lastMs = 0L

    private val frame = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val dt = if (Transition.active(context)) Math.min(now - lastMs, 32L).toFloat() else 1e6f
            lastMs = now
            val half = cellPx / 2f - insetPx
            val center = if (dragging) {
                fingerY.coerceIn(cellPx / 2f, cellPx * (tabs.size - 0.5f))
            } else {
                cellPx * (selected + 0.5f)
            }
            val down = center > (indicatorTop + indicatorBottom) / 2f
            indicatorTop = approach(indicatorTop, center - half, dt, if (down) LAG_MS else LEAD_MS)
            indicatorBottom =
                approach(indicatorBottom, center + half, dt, if (down) LEAD_MS else LAG_MS)
            val maxLength = 2f * half + STRETCH_MAX_CELLS * cellPx
            if (indicatorBottom - indicatorTop > maxLength) {
                if (down) {
                    indicatorTop = indicatorBottom - maxLength
                } else {
                    indicatorBottom = indicatorTop + maxLength
                }
            }
            lift = approach(lift, if (dragging) 1f else 0f, dt, LEAD_MS, 0.01f)
            invalidate()
            running = dragging ||
                lift != 0f ||
                indicatorTop != center - half ||
                indicatorBottom != center + half
            if (running) postOnAnimation(this)
        }
    }

    private val longPress = Runnable {
        if (pressed < 0) {
            return@Runnable
        }
        longFired = true
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val callback = listener
        if (callback != null) {
            callback.onLongPress(pressed)
        }
    }

    init {
        widthPx = Theme.dp(context, WIDTH_DP.toFloat()).toInt()
        cellPx = Theme.dp(context, CELL_DP).toInt()
        insetPx = Theme.dp(context, INSET_DP).toInt()
        radiusPx = Theme.dp(context, Theme.RADIUS_ROW)
        glyphCell = PixelArt.cell(widthPx, cellPx, FRACTION_GLYPH)
        slop = ViewConfiguration.get(context).scaledTouchSlop
        textPaint.typeface = Theme.font(context)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = Theme.dp(context, LETTER_DP)
    }

    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    fun addTab(name: String, pattern: Array<String>?) {
        tabs.add(Tab(name, pattern))
        updateDescription()
        requestLayout()
        invalidate()
    }

    fun clear() {
        stopMove()
        tabs.clear()
        selected = 0
        pressed = -1
        indicatorReady = false
        updateDescription()
        requestLayout()
        invalidate()
    }

    fun nameAt(index: Int): String = if (index >= 0 && index < tabs.size) tabs[index].name else ""

    fun setSelected(index: Int) {
        if (index < 0 || index >= tabs.size || index == selected) {
            return
        }
        selected = index
        updateDescription()
        animateIndicator()
        ensureVisible(index)
    }

    private fun updateDescription() {
        setContentDescription(
            if (tabs.isEmpty() || selected >= tabs.size) {
                null
            } else {
                "Kategori: " + tabs[selected].name
            }
        )
    }

    private fun indexAt(y: Float): Int {
        val index = (y / cellPx).toInt()
        return if (y >= 0f && index < tabs.size) index else -1
    }

    private fun topOf(index: Int): Float = (index * cellPx + insetPx).toFloat()

    private fun bottomOf(index: Int): Float = ((index + 1) * cellPx - insetPx).toFloat()

    private fun snapIndicator() {
        indicatorTop = topOf(selected)
        indicatorBottom = bottomOf(selected)
        indicatorReady = true
    }

    private fun stopMove() {
        removeCallbacks(frame)
        running = false
        dragging = false
        lift = 0f
    }

    private fun approach(from: Float, to: Float, dt: Float, tau: Float, snap: Float = 0.5f): Float {
        val next = to + (from - to) * Math.exp((-dt / tau).toDouble()).toFloat()
        return if (Math.abs(next - to) < snap) to else next
    }

    private fun animateIndicator() {
        if (!isLaidOut || !indicatorReady) {
            indicatorReady = false
            invalidate()
        } else if (!running) {
            running = true
            lastMs = SystemClock.uptimeMillis()
            postOnAnimation(frame)
        }
    }

    private fun dragTo(y: Float) {
        fingerY = y
        val index = (y / cellPx).toInt().coerceIn(0, tabs.size - 1)
        if (index != selected) {
            selected = index
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            updateDescription()
            ensureVisible(index)
            listener?.onSelect(index)
        }
        animateIndicator()
    }

    private fun ensureVisible(index: Int) {
        if (!isLaidOut) {
            return
        }
        scrollTarget.set(0, index * cellPx - cellPx / 2, widthPx, (index + 1) * cellPx + cellPx / 2)
        requestRectangleOnScreen(scrollTarget, false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(widthPx, widthMeasureSpec),
            resolveSize(cellPx * tabs.size, heightMeasureSpec)
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            downY = event.y
            pressed = indexAt(downY)
            longFired = false
            if (pressed == selected) parent?.requestDisallowInterceptTouchEvent(true)
            if (pressed >= 0) {
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            invalidate()
            true
        }

        MotionEvent.ACTION_MOVE -> {
            if (!dragging && pressed >= 0 && Math.abs(event.y - downY) > slop) {
                removeCallbacks(longPress)
                pressed = -1
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            if (dragging) dragTo(event.y)
            true
        }

        MotionEvent.ACTION_UP -> {
            removeCallbacks(longPress)
            val index = pressed
            pressed = -1
            dragging = false
            animateIndicator()
            if (index >= 0 && !longFired) {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                listener?.onSelect(index)
            }
            invalidate()
            true
        }

        MotionEvent.ACTION_CANCEL -> {
            removeCallbacks(longPress)
            pressed = -1
            dragging = false
            animateIndicator()
            invalidate()
            true
        }

        else -> super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPress)
        stopMove()
        if (indicatorReady && tabs.isNotEmpty()) {
            snapIndicator()
        }
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (tabs.isEmpty()) {
            return
        }
        val w = width
        if (!indicatorReady) {
            snapIndicator()
        }

        if (pressed >= 0 && pressed < tabs.size) {
            fill.color = Theme.HEADER_PRESS
            rect.set(insetPx.toFloat(), topOf(pressed), w + radiusPx, bottomOf(pressed))
            canvas.drawRoundRect(rect, radiusPx, radiusPx, fill)
        }

        fill.color = Theme.ICON_BOX
        rect.set(insetPx.toFloat(), indicatorTop, w + radiusPx, indicatorBottom)
        canvas.drawRoundRect(rect, radiusPx, radiusPx, fill)

        for (i in 0 until tabs.size) {
            val tab = tabs[i]
            val tabTop = topOf(i)
            val tabBottom = bottomOf(i)
            val overlap = Math.min(indicatorBottom, tabBottom) - Math.max(indicatorTop, tabTop)
            val cover = if (overlap <= 0f) 0f else Math.min(1f, overlap / (tabBottom - tabTop))

            val save = canvas.save()
            canvas.translate(0f, (i * cellPx).toFloat())
            val scale = 1f + LIFT_SCALE * lift * cover
            canvas.scale(scale, scale, w / 2f, cellPx / 2f)
            val idle = tab.idle
            val active = tab.active
            if (idle != null && active != null) {
                if (cover < 1f) {
                    glyphPaint.alpha = Math.round(255f * (1f - cover))
                    PixelArt.image(canvas, idle, glyphPaint, target, w, cellPx, glyphCell)
                }
                if (cover > 0f) {
                    glyphPaint.alpha = Math.round(255f * cover)
                    PixelArt.image(canvas, active, glyphPaint, target, w, cellPx, glyphCell)
                }
                glyphPaint.alpha = 255
            } else {
                textPaint.color = Theme.mix(Theme.TITLE_TEXT, Theme.ICON_LIGHT, cover)
                val baseline = cellPx / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
                canvas.drawText(tab.letter, w / 2f, baseline, textPaint)
            }
            canvas.restoreToCount(save)
        }
    }
}
