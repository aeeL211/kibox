/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 */

package aeeL.mods.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

class WoodFrame(context: Context) : Drawable() {
    private companion object {
        private val WOOD: Int = Theme.ICON_BOX
        private val OUTLINE: Int = 0xFF1B1209.toInt()
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private val radius: Float
    private val outline: Float

    init {
        radius = Theme.dp(context, Theme.RADIUS_PANEL)
        outline = Math.max(1f, Theme.dp(context, 1f))
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) {
            return
        }

        paint.style = Paint.Style.FILL
        paint.color = WOOD
        rect.set(b)
        canvas.drawRoundRect(rect, radius, radius, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = outline
        paint.color = OUTLINE
        rect.set(
            b.left + outline / 2f,
            b.top + outline / 2f,
            b.right - outline / 2f,
            b.bottom - outline / 2f
        )
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
