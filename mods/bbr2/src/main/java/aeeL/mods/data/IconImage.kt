package aeeL.mods.data

import android.annotation.TargetApi
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import java.nio.ByteBuffer

/**
 * WebView replacement for floating icons. It only uses Android's built-in decoders,
 * so there is no Chromium renderer process, no HTML, and far less memory.
 *
 * Android 9 and up: ImageDecoder. Animated GIF and WebP become
 * AnimatedImageDrawable decoded on the system's own thread.
 * Android 8 and below: GIF uses android.graphics.Movie, other images use
 * BitmapFactory.
 *
 * Images are always decoded with the longest side at most [MAX_PX],
 * far above the on-screen icon size, so large GIFs do not consume memory.
 */
object IconImage {
    private const val MAX_PX = 256

    /** Null when this is not a decodable image. Safe to call from a background thread. */
    @JvmStatic
    fun create(resources: Resources, content: ByteArray?): Drawable? {
        if (content == null || content.isEmpty()) {
            return null
        }
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                return decodeModern(content)
            }
            return decodeLegacy(resources, content)
        } catch (t: Throwable) {
            return null
        }
    }

    /** A Movie is only correct when drawn through a software layer. */
    @JvmStatic
    fun needsSoftwareLayer(drawable: Drawable?): Boolean = drawable is LegacyGif

    @JvmStatic
    fun setAnimationRunning(drawable: Drawable?, running: Boolean) {
        if (drawable !is Animatable) {
            return
        }
        if (running && !drawable.isRunning()) {
            drawable.start()
        } else if (!running && drawable.isRunning()) {
            drawable.stop()
        }
    }

    @TargetApi(28)
    private fun decodeModern(content: ByteArray): Drawable {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(content))
        val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            val longestSide = Math.max(width, height)
            if (longestSide > MAX_PX) {
                val scale = MAX_PX.toFloat() / longestSide
                decoder.setTargetSize(
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale))
                )
            }
        }
        if (drawable is AnimatedImageDrawable) {
            drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        }
        return drawable
    }

    @Suppress("DEPRECATION")
    private fun decodeLegacy(resources: Resources, content: ByteArray): Drawable? {
        val isGif = content.size >= 4 && content[0] == 'G'.code.toByte() &&
            content[1] == 'I'.code.toByte() && content[2] == 'F'.code.toByte()
        if (isGif) {
            val movie = Movie.decodeByteArray(content, 0, content.size)
            // Movie keeps the full frame size, so an oversized GIF is refused
            // instead of drawn. The menu then keeps the built-in icon.
            if (movie != null && movie.duration() > 0 && movie.width() > 0 &&
                movie.height() > 0 &&
                Math.max(movie.width(), movie.height()) <= MAX_PX
            ) {
                return LegacyGif(movie)
            }
        }

        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(content, 0, content.size, bounds)
        val longestSide = Math.max(bounds.outWidth, bounds.outHeight)
        if (longestSide <= 0) {
            return null
        }

        var sampleSize = 1
        while (longestSide / (sampleSize * 2) >= MAX_PX) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options()
        options.inSampleSize = sampleSize
        var bitmap = BitmapFactory.decodeByteArray(content, 0, content.size, options) ?: return null
        // inSampleSize only halves, so a 500 px image still lands above the cap.
        // One exact scale keeps the decoded bitmap at the same limit as
        // ImageDecoder on Android 9 and up.
        val decodedSide = Math.max(bitmap.width, bitmap.height)
        if (decodedSide > MAX_PX) {
            val scale = MAX_PX.toFloat() / decodedSide
            val scaled = Bitmap.createScaledBitmap(
                bitmap,
                Math.max(1, Math.round(bitmap.width * scale)),
                Math.max(1, Math.round(bitmap.height * scale)),
                true
            )
            if (scaled !== bitmap) {
                bitmap.recycle()
            }
            bitmap = scaled
        }
        return BitmapDrawable(resources, bitmap)
    }

    /** Animated GIF for Android 8 and below. Only runs while start() is active. */
    @Suppress("DEPRECATION")
    private class LegacyGif(private val movie: Movie) :
        Drawable(),
        Animatable {
        private val duration = Math.max(1, movie.duration())
        private var running = false
        private var startedAt = 0L

        override fun draw(canvas: Canvas) {
            val frame = bounds
            if (frame.isEmpty()) {
                return
            }
            val time = if (running) {
                ((SystemClock.uptimeMillis() - startedAt) % duration).toInt()
            } else {
                0
            }
            movie.setTime(time)

            val scale = Math.min(
                frame.width().toFloat() / movie.width(),
                frame.height().toFloat() / movie.height()
            )
            val dx = frame.left + (frame.width() - movie.width() * scale) / 2f
            val dy = frame.top + (frame.height() - movie.height() * scale) / 2f
            canvas.save()
            canvas.translate(dx, dy)
            canvas.scale(scale, scale)
            movie.draw(canvas, 0f, 0f)
            canvas.restore()

            if (running) {
                invalidateSelf()
            }
        }

        override fun getIntrinsicWidth(): Int = movie.width()

        override fun getIntrinsicHeight(): Int = movie.height()

        override fun setAlpha(alpha: Int) {
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        override fun start() {
            startedAt = SystemClock.uptimeMillis()
            running = true
            invalidateSelf()
        }

        override fun stop() {
            running = false
        }

        override fun isRunning(): Boolean = running
    }
}
