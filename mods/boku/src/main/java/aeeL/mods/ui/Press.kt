/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 */

package aeeL.mods.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

object Press {
    private const val IN_MS = 60L
    private const val OUT_MS = 220L
    private const val MIN_VISIBLE_MS = 110L
    private const val FLASH_MS = 280L

    @SuppressLint("ClickableViewAccessibility")
    @JvmStatic
    @JvmOverloads
    fun attach(
        source: View,
        target: View = source,
        insetHDp: Float = 0f,
        insetVDp: Float = 0f,
        radiusDp: Float = Theme.RADIUS_ROW
    ) {
        val slop = ViewConfiguration.get(source.context).scaledTouchSlop
        val ring = outline(target, insetHDp, insetVDp, radiusDp)
        source.setOnTouchListener(object : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var downAt = 0L
            private var slid = false
            private val finish = Runnable {
                ring?.hold(false)
                if (target !== source) {
                    target.isPressed = false
                }
            }

            override fun onTouch(view: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        downAt = event.eventTime
                        slid = false
                        source.removeCallbacks(finish)
                        ring?.hold(true)
                        target.isPressed = true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        if (!slid &&
                            Math.hypot(
                                (event.rawX - downX).toDouble(),
                                (event.rawY - downY).toDouble()
                            ) > slop
                        ) {
                            slid = true
                            ring?.hold(false)
                        }
                    }

                    MotionEvent.ACTION_UP -> {
                        if (!slid) {
                            source.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                        val left = MIN_VISIBLE_MS - (event.eventTime - downAt)
                        source.postDelayed(finish, Math.max(0L, left))
                    }

                    MotionEvent.ACTION_CANCEL -> source.post(finish)
                }
                return false
            }
        })
    }

    @JvmStatic
    fun setOn(target: View, on: Boolean, animate: Boolean): Boolean {
        val ring = outline(target, 0f, 0f, Theme.RADIUS_ROW)
        if (ring == null) {
            return false
        }
        ring.on = on
        ring.update(animate)
        return true
    }

    @JvmStatic
    fun flash(target: View) {
        val ring = outline(target, 0f, 0f, Theme.RADIUS_ROW)
        if (ring == null) {
            return
        }
        ring.hold(true)
        target.removeCallbacks(ring.releaseFlash)
        target.postDelayed(ring.releaseFlash, FLASH_MS)
    }

    private fun outline(target: View, insetHDp: Float, insetVDp: Float, radiusDp: Float): Outline? {
        if (Build.VERSION.SDK_INT < 23) {
            return null
        }
        val tag = target.tag
        if (tag is Outline) {
            return tag
        }
        if (tag != null) {
            return null
        }
        val outline = Outline(target, insetHDp, insetVDp, radiusDp)
        target.tag = outline
        return outline
    }

    private class Outline(val view: View, insetHDp: Float, insetVDp: Float, radiusDp: Float) {
        val drawable: Drawable
        var held = false
        var on = false
        var alpha = 0
        var animator: ValueAnimator? = null
        val releaseFlash = Runnable {
            hold(false)
        }

        init {
            val context = view.context
            var ring = Theme.ring(context, radiusDp)
            if (insetHDp > 0f || insetVDp > 0f) {
                val h = Theme.dp(context, insetHDp).toInt()
                val v = Theme.dp(context, insetVDp).toInt()
                ring = InsetDrawable(ring, h, v, h, v)
            }
            drawable = ring
            drawable.setAlpha(0)
            view.foreground = ring
        }

        fun hold(value: Boolean) {
            held = value
            update(true)
        }

        fun update(animate: Boolean) {
            val target = if (held || on) 255 else 0
            val running = animator
            if (running != null) {
                running.cancel()
                animator = null
            }
            if (alpha == target) {
                return
            }
            if (!animate || !view.isShown || !Transition.active(view.context)) {
                alpha = target
                drawable.setAlpha(target)
                return
            }
            val incoming = target > alpha
            val next = ValueAnimator.ofInt(alpha, target)
            next.duration = if (incoming) IN_MS else OUT_MS
            next.interpolator = if (incoming) Transition.EASE_OUT else Transition.STANDARD
            next.addUpdateListener { animation ->
                alpha = animation.animatedValue as Int
                drawable.setAlpha(alpha)
            }
            animator = next
            next.start()
        }
    }
}
