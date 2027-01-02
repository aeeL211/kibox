package aeeL.mods.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator

/** Tab horizontal ala menu arcade balap: ikon di atas, nama di bawah. */
class CategoryRail(context: Context) : View(context) {
    companion object {
        const val WIDTH_DP = 36
        const val HEIGHT_DP = 52f
        const val INSET_DP = 3f
        private const val TAB_DP = 64f
    }

    interface Listener {
        fun onSelect(index: Int)
        fun onLongPress(index: Int)
    }

    private class Tab(val name: String, val pattern: Array<String>?) {
        val idle by lazy {
            pattern?.let { PixelArt.create(it, Theme.TITLE_TEXT, Theme.ICON_LIGHT, Theme.ICON_BOX) }
        }
    }

    private val tabs = ArrayList<Tab>()
    private var listener: Listener? = null
    private var selected = 0
    private var bornAt = 0L
    private val bounce = OvershootInterpolator(3f)

    private val tabW = Theme.dp(context, TAB_DP).toInt()
    private val tabH = Theme.dp(context, HEIGHT_DP).toInt()
    private val iconH = (tabH * 0.62f).toInt()
    private val radius = Theme.dp(context, 9f)
    private val gap = Theme.dp(context, 2f)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = PixelArt.crispPaint()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Theme.font(context)
        textAlign = Paint.Align.CENTER
        textSize = Theme.dp(context, 11f)
        setShadowLayer(gap / 2f, 0f, gap / 2f, Theme.OUTLINE)
    }
    private val rect = RectF()
    private val target = Rect()

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val i = (e.x / tabW).toInt()
            if (i in tabs.indices) {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                listener?.onSelect(i)
            }
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            val i = (e.x / tabW).toInt()
            if (i in tabs.indices) listener?.onLongPress(i)
        }
    })

    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    fun addTab(name: String, pattern: Array<String>?) {
        tabs.add(Tab(name, pattern))
        requestLayout()
        invalidate()
    }

    fun clear() {
        tabs.clear()
        selected = 0
        requestLayout()
        invalidate()
    }

    fun nameAt(index: Int): String = tabs.getOrNull(index)?.name ?: ""

    fun setSelected(index: Int) {
        if (index !in tabs.indices || index == selected) return
        selected = index
        bornAt = android.os.SystemClock.uptimeMillis()
        contentDescription = "Kategori: " + tabs[index].name
        requestRectangleOnScreen(Rect(index * tabW, 0, (index + 1) * tabW, tabH), false)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(tabW * tabs.size, resolveSize(tabH, heightMeasureSpec))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event)

    override fun onDraw(canvas: Canvas) {
        val age = (android.os.SystemClock.uptimeMillis() - bornAt) / 260f
        val t = if (Transition.active(context)) age.coerceIn(0f, 1f) else 1f
        for ((i, tab) in tabs.withIndex()) {
            val on = i == selected
            val lift = if (on) bounce.getInterpolation(t) else 0f
            val top = gap * 4f * (1f - lift)
            val save = canvas.save()
            canvas.translate((i * tabW).toFloat(), 0f)
            // bingkai gelap, lalu muka tab; tab aktif menyatu dengan isi panel
            rect.set(gap / 2f, top, tabW - gap / 2f, tabH + radius)
            fill.color = Theme.OUTLINE
            canvas.drawRoundRect(rect, radius, radius, fill)
            rect.inset(gap, gap)
            fill.color = if (on) Theme.BODY else Theme.ROW
            canvas.drawRoundRect(rect, radius, radius, fill)
            canvas.translate(0f, top / 2f)
            val bitmap = if (on) PixelArt.defaultPattern(tab.pattern) else tab.idle
            if (bitmap != null) {
                PixelArt.image(canvas, bitmap, glyphPaint, target, tabW, iconH,
                    PixelArt.cell(tabW, iconH, 0.85f))
            }
            text.color = if (on) Theme.ACTIVE_BORDER else Theme.TITLE_TEXT
            var label = tab.name
            val max = tabW - gap * 5f
            if (text.measureText(label) > max) {
                label = label.take(text.breakText(label, true, max - text.measureText("…"), null)) + "…"
            }
            canvas.drawText(label, tabW / 2f, tabH - gap * 4f, text)
            canvas.restoreToCount(save)
        }
        if (t < 1f) postInvalidateOnAnimation()
    }
}
