/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 */

package aeeL.mods.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.util.IdentityHashMap

object PixelArt {
    const val COLUMNS = 16

    private const val TONE_BRIGHT = '1'
    private const val TONE_MEDIUM = '2'
    private const val TONE_DARK = '3'

    private val cache: MutableMap<Array<String>, Bitmap> = IdentityHashMap()

    @Synchronized
    @JvmStatic
    fun defaultPattern(pattern: Array<String>?): Bitmap? {
        if (pattern == null) {
            return null
        }
        var bitmap = cache[pattern]
        if (bitmap == null) {
            bitmap = create(pattern, Theme.ICON_LIGHT, Theme.ICON_MID, Theme.ICON_DARK)
            if (bitmap != null) {
                cache[pattern] = bitmap
            }
        }
        return bitmap
    }

    @JvmStatic
    fun create(pattern: Array<String>?, bright: Int, current: Int, dark: Int): Bitmap? {
        if (pattern == null || pattern.isEmpty()) {
            return null
        }

        val height = pattern.size
        var width = 0
        for (row in pattern) {
            width = Math.max(width, row.length)
        }
        if (width == 0) {
            return null
        }

        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val row = pattern[y]
            for (x in 0 until row.length) {
                val content = row[x]
                if (content == TONE_BRIGHT) {
                    pixels[y * width + x] = bright
                } else if (content == TONE_MEDIUM) {
                    pixels[y * width + x] = current
                } else if (content == TONE_DARK) {
                    pixels[y * width + x] = dark
                }
            }
        }

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }

    @JvmStatic
    fun crispPaint(): Paint {
        val paint = Paint()
        paint.isAntiAlias = false
        paint.isFilterBitmap = false
        paint.isDither = false
        return paint
    }

    @JvmStatic
    fun cell(width: Int, height: Int, fraction: Float): Int {
        val cell = Math.floor((Math.min(width, height) * fraction / COLUMNS).toDouble()).toInt()
        return Math.max(1, cell)
    }

    @JvmStatic
    fun image(
        canvas: Canvas,
        bitmap: Bitmap?,
        paint: Paint,
        target: Rect,
        width: Int,
        height: Int,
        cell: Int
    ) {
        if (bitmap == null) {
            return
        }
        val w = bitmap.width * cell
        val h = bitmap.height * cell
        val left = Math.round((width - w) / 2f)
        val top = Math.round((height - h) / 2f)
        target.set(left, top, left + w, top + h)
        canvas.drawBitmap(bitmap, null, target, paint)
    }
}
