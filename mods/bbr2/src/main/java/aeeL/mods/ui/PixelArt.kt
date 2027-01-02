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
            bitmap = create(pattern, 0xFFFFE94D.toInt(), Theme.SWITCH_ON_TRACK, 0xFFD7331C.toInt())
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

        var big = pixels
        var w = width
        var h = height
        repeat(2) {
            big = scale2x(big, w, h)
            w *= 2
            h *= 2
        }
        val base = big.copyOf()
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (base[y * w + x] != 0) continue
                val near = (-2..2).any { dy ->
                    (-2..2).any { dx ->
                        y + dy in 0 until h && x + dx in 0 until w && base[(y + dy) * w + x + dx] != 0
                    }
                }
                if (near) big[y * w + x] = Theme.OUTLINE
            }
        }

        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(big, 0, w, 0, 0, w, h)
        return bitmap
    }

    private fun scale2x(p: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(w * h * 4)
        fun at(x: Int, y: Int) = if (x in 0 until w && y in 0 until h) p[y * w + x] else 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val e = at(x, y)
                val up = at(x, y - 1)
                val left = at(x - 1, y)
                val right = at(x + 1, y)
                val down = at(x, y + 1)
                val edge = up != down && left != right
                val o = y * w * 4 + x * 2
                out[o] = if (edge && left == up) left else e
                out[o + 1] = if (edge && up == right) right else e
                out[o + w * 2] = if (edge && left == down) left else e
                out[o + w * 2 + 1] = if (edge && down == right) right else e
            }
        }
        return out
    }

    @JvmStatic
    fun crispPaint(): Paint {
        val paint = Paint()
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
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
        val w = bitmap.width * cell / 4
        val h = bitmap.height * cell / 4
        val left = Math.round((width - w) / 2f)
        val top = Math.round((height - h) / 2f)
        target.set(left, top, left + w, top + h)
        canvas.drawBitmap(bitmap, null, target, paint)
    }
}
