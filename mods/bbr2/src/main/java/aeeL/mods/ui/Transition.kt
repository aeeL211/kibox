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
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import android.widget.SeekBar
import java.util.WeakHashMap

object Transition {
    const val DURATION_ENTER = 220L

    const val DURATION_EXIT = 150L

    const val DURATION_FADE = 150L

    const val DURATION_PRESS_DOWN = 70L

    const val DURATION_PRESS_UP = 140L

    const val DURATION_SPIN = 500L

    const val DURATION_SLIDE = 240L
    const val FOLD_MIN_MS = 160L
    const val FOLD_MAX_MS = 260L

    const val ENTER_SCALE = 0.94f
    const val EXIT_SCALE = 0.95f

    private const val SWAP_SHIFT_DP = 10f

    private const val FIRST_FRAME_TIMEOUT_MS = 120L
    const val REVEAL_IN_MS = 240L
    const val REVEAL_OUT_MS = 170L

    @JvmField
    val EASE_OUT: Interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)

    @JvmField
    val EASE_IN: Interpolator = PathInterpolator(0.4f, 0f, 1f, 1f)

    @JvmField
    val STANDARD: Interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    @JvmField
    val EASE_OUT_STRONG: Interpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)

    private val folds: MutableMap<View, ValueAnimator> = WeakHashMap()

    private val waiting: MutableMap<View, BooleanArray> = WeakHashMap()
    private val reveals: MutableMap<View, Reveal> = WeakHashMap()
    private val slides: MutableMap<SeekBar, ValueAnimator> = WeakHashMap()

    private var checkedAt = 0L
    private var cachedActive = true

    @JvmStatic
    fun active(context: Context): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - checkedAt > 1000L) {
            checkedAt = now
            try {
                cachedActive = Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                ) > 0f
            } catch (t: Throwable) {
                cachedActive = true
            }
        }
        return cachedActive
    }

    @JvmStatic
    fun appear(view: View, alphaEnd: Float) {
        appear(view, alphaEnd, 0L)
    }

    @JvmStatic
    fun startWhenDrawn(view: View, start: Runnable) {
        cancelWaiting(view)
        val cancelled = booleanArrayOf(false)
        val started = booleanArrayOf(false)
        waiting[view] = cancelled
        val once = Runnable {
            if (started[0] || cancelled[0]) {
                return@Runnable
            }
            started[0] = true
            waiting.remove(view)
            start.run()
        }
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val observer = view.viewTreeObserver
                if (observer.isAlive) {
                    observer.removeOnPreDrawListener(this)
                }
                once.run()
                return true
            }
        }
        view.viewTreeObserver.addOnPreDrawListener(listener)
        view.postDelayed(
            Runnable {
                val observer = view.viewTreeObserver
                if (observer.isAlive) {
                    observer.removeOnPreDrawListener(listener)
                }
                once.run()
            },
            FIRST_FRAME_TIMEOUT_MS
        )
    }

    @JvmStatic
    fun cancelWaiting(view: View) {
        val flag = waiting.remove(view)
        if (flag != null) {
            flag[0] = true
        }
    }

    @JvmStatic
    fun enter(view: View, scaleFrom: Float) {
        view.animate().cancel()
        cancelWaiting(view)
        if (!active(view.context)) {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            return
        }
        view.alpha = 0f
        view.scaleX = scaleFrom
        view.scaleY = scaleFrom
        startWhenDrawn(
            view,
            Runnable {
                view.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0L)
                    .setDuration(DURATION_ENTER).setInterpolator(EASE_OUT).withLayer().start()
            }
        )
    }

    @JvmStatic
    fun exit(view: View, scaleTo: Float, end: Runnable?) {
        view.animate().cancel()
        cancelWaiting(view)
        if (!active(view.context)) {
            end?.run()
            return
        }
        view.animate().alpha(0f).scaleX(scaleTo).scaleY(scaleTo).setStartDelay(0L)
            .setDuration(DURATION_EXIT).setInterpolator(EASE_IN).withLayer()
            .withEndAction(
                Runnable {
                    end?.run()
                    view.alpha = 1f
                    view.scaleX = 1f
                    view.scaleY = 1f
                }
            ).start()
    }

    @JvmStatic
    fun appear(view: View, alphaEnd: Float, delay: Long) {
        view.animate().cancel()
        if (!active(view.context)) {
            view.alpha = alphaEnd
            return
        }
        view.alpha = 0f
        view.animate().alpha(alphaEnd).setStartDelay(delay).setDuration(DURATION_FADE)
            .setInterpolator(EASE_OUT).withLayer().start()
    }

    @JvmStatic
    fun swap(view: View, forward: Boolean, change: Runnable) {
        view.animate().cancel()
        cancelWaiting(view)
        if (!active(view.context)) {
            change.run()
            view.alpha = 1f
            view.translationX = 0f
            return
        }
        val shift = SWAP_SHIFT_DP * view.resources.displayMetrics.density
        view.animate().alpha(0f).translationX(if (forward) -shift else shift)
            .setStartDelay(0L).setDuration(DURATION_EXIT - 30L)
            .setInterpolator(EASE_IN).withLayer()
            .withEndAction(
                Runnable {
                    change.run()
                    view.alpha = 0f
                    view.translationX = if (forward) shift * 1.5f else -shift * 1.5f
                    startWhenDrawn(
                        view,
                        Runnable {
                            view.animate().alpha(1f).translationX(0f).setStartDelay(0L)
                                .setDuration(DURATION_ENTER).setInterpolator(EASE_OUT)
                                .withLayer().start()
                        }
                    )
                }
            ).start()
    }

    @JvmStatic
    fun dim(window: Window?, from: Float, to: Float) {
        if (window == null) {
            return
        }
        if (!active(window.context)) {
            window.setDimAmount(to)
            return
        }
        val animator = ValueAnimator.ofFloat(from, to)
        animator.duration = if (to > from) DURATION_ENTER else DURATION_EXIT
        animator.interpolator = STANDARD
        animator.addUpdateListener { animation ->
            try {
                window.setDimAmount(animation.animatedValue as Float)
            } catch (ignored: Throwable) {
            }
        }
        animator.start()
    }

    @JvmStatic
    fun slide(seekBar: SeekBar, progress: Int) {
        stopSlide(seekBar)
        val from = seekBar.progress
        if (from == progress || !active(seekBar.context)) {
            seekBar.progress = progress
            return
        }
        val animator = ValueAnimator.ofInt(from, progress)
        animator.duration = DURATION_SLIDE
        animator.interpolator = STANDARD
        animator.addUpdateListener { animation ->
            seekBar.progress =
                animation.animatedValue as Int
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (slides[seekBar] === animation) {
                    slides.remove(seekBar)
                }
            }
        })
        slides[seekBar] = animator
        animator.start()
    }

    @JvmStatic
    fun stopSlide(seekBar: SeekBar) {
        val animator = slides.remove(seekBar)
        if (animator != null) {
            animator.cancel()
        }
    }

    @JvmStatic
    fun fold(content: View, open: Boolean) {
        val old = folds.remove(content)
        if (old != null) {
            old.cancel()
        }

        val params = content.layoutParams
        val parent = content.parent as? View
        val widthParent = parent?.width ?: 0
        if (params == null ||
            widthParent <= 0 ||
            content.windowToken == null ||
            !active(content.context)
        ) {
            if (params != null) {
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            content.alpha = 1f
            content.visibility = if (open) View.VISIBLE else View.GONE
            content.requestLayout()
            return
        }

        val initial: Int
        val end: Int
        if (open) {
            content.measure(
                View.MeasureSpec.makeMeasureSpec(
                    widthParent,
                    View.MeasureSpec.EXACTLY
                ),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            initial = if (content.visibility == View.VISIBLE) content.height else 0
            end = content.measuredHeight
            params.height = initial
            content.visibility = View.VISIBLE
        } else {
            initial = content.height
            end = 0
        }

        val density = content.resources.displayMetrics.density
        val duration = Math.max(
            FOLD_MIN_MS.toFloat(),
            Math.min(
                FOLD_MAX_MS.toFloat(),
                Math.abs(end - initial) / density * 0.9f
            )
        ).toLong()
        val alphaStart = content.alpha
        val alphaEnd = if (open) 1f else 0f

        val cancelled = booleanArrayOf(false)
        val animator = ValueAnimator.ofInt(initial, end)
        animator.duration = duration
        animator.interpolator = STANDARD
        animator.addUpdateListener { animation ->
            params.height = animation.animatedValue as Int
            content.alpha = alphaStart + (alphaEnd - alphaStart) * animation.animatedFraction
            content.layoutParams = params
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                cancelled[0] = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (cancelled[0]) {
                    return
                }
                folds.remove(content)
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                content.alpha = 1f
                content.visibility = if (open) View.VISIBLE else View.GONE
                content.layoutParams = params
            }
        })
        folds[content] = animator
        animator.start()
    }

    const val MORPH_OPEN_MS = 320L
    const val MORPH_CLOSE_MS = 240L

    private const val MORPH_SCALE = 0.3f

    private const val MORPH_FADE = 0.85f

    private const val MORPH_ICON = 0.35f

    private val morphs: MutableMap<View, Morph> = WeakHashMap()

    private fun morphOf(panel: View): Morph {
        val existing = morphs[panel]
        if (existing != null) {
            return existing
        }
        val created = Morph()
        morphs[panel] = created
        return created
    }

    private fun clamp(v: Float): Float = if (v < 0f) {
        0f
    } else if (v > 1f) {
        1f
    } else {
        v
    }

    private fun applyMorph(panel: View, icon: View, m: Morph, iconAlpha: Float) {
        val p = m.progress
        val s = MORPH_SCALE + (1f - MORPH_SCALE) * p
        panel.scaleX = s
        panel.scaleY = s
        panel.alpha = clamp(p / MORPH_FADE)
        val k = if (m.iconShown) 1f - clamp(p / MORPH_ICON) else 0f
        val iconScale = 0.7f + 0.3f * k
        icon.alpha = iconAlpha * k
        icon.scaleX = iconScale
        icon.scaleY = iconScale
    }

    @JvmStatic
    fun panelOpen(panel: View, icon: View, iconAlpha: Float, end: Runnable?) {
        morph(panel, icon, 1f, iconAlpha, end)
    }

    @JvmStatic
    fun panelClose(panel: View, icon: View, showIcon: Boolean, iconAlpha: Float, end: Runnable?) {
        morphOf(panel).iconShown = showIcon
        morph(panel, icon, 0f, iconAlpha, end)
    }

    @JvmStatic
    fun cancelMorph(panel: View) {
        val m = morphs[panel]
        if (m != null) {
            val animator = m.animator
            if (animator != null) {
                animator.cancel()
                m.animator = null
            }
        }
        cancelWaiting(panel)
        panel.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    private fun morph(panel: View, icon: View, to: Float, iconAlpha: Float, end: Runnable?) {
        val m = morphOf(panel)
        val running = m.animator
        if (running != null) {
            running.cancel()
            m.animator = null
        }
        cancelWaiting(panel)
        val from = m.progress
        if (from == to || !active(panel.context)) {
            m.progress = to
            applyMorph(panel, icon, m, iconAlpha)
            if (end != null) {
                end.run()
            }
            return
        }

        val opening = to > from
        val base = if (opening) MORPH_OPEN_MS else MORPH_CLOSE_MS
        val animator = ValueAnimator.ofFloat(from, to)
        animator.duration = (base * Math.max(0.5f, Math.abs(to - from))).toLong()
        animator.interpolator = if (opening) android.view.animation.OvershootInterpolator(1.8f) else STANDARD
        val cancelled = booleanArrayOf(false)
        animator.addUpdateListener { animation ->
            m.progress = animation.animatedValue as Float
            applyMorph(panel, icon, m, iconAlpha)
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                cancelled[0] = true
            }

            override fun onAnimationEnd(animation: Animator) {
                panel.setLayerType(View.LAYER_TYPE_NONE, null)
                if (cancelled[0]) {
                    return
                }
                m.animator = null
                m.progress = to
                applyMorph(panel, icon, m, iconAlpha)
                if (end != null) {
                    end.run()
                }
            }
        })

        m.animator = animator
        panel.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        applyMorph(panel, icon, m, iconAlpha)
        if (from > 0f) {
            animator.start()
            return
        }
        startWhenDrawn(
            panel,
            Runnable {
                if (m.animator === animator) {
                    animator.start()
                }
            }
        )
    }

    private fun stateOf(view: View): Reveal {
        val existing = reveals[view]
        if (existing != null) {
            return existing
        }
        val created = Reveal()
        val params = view.layoutParams
        if (params is ViewGroup.MarginLayoutParams) {
            created.marginTop = params.topMargin
            created.marginBottom = params.bottomMargin
        }
        created.fraction = if (view.visibility == View.VISIBLE) 1f else 0f
        reveals[view] = created
        return created
    }

    private fun applyReveal(view: View, r: Reveal, f: Float, settled: Boolean) {
        val params = view.layoutParams ?: return
        if (settled) {
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT
            view.alpha = 1f
        } else {
            params.height = Math.round(r.full * f)
            view.alpha = f
        }
        if (params is ViewGroup.MarginLayoutParams) {
            val k = if (settled) 1f else f
            params.topMargin = Math.round(r.marginTop * k)
            params.bottomMargin = Math.round(r.marginBottom * k)
        }
        view.layoutParams = params
    }

    @JvmStatic
    fun reveal(view: View, show: Boolean, delay: Long, animate: Boolean) {
        val r = stateOf(view)
        val running = r.animator
        if (running != null) {
            running.cancel()
            r.animator = null
        }
        val parent = view.parent as? View
        val canAnimate = animate &&
            parent != null &&
            parent.width > 0 &&
            parent.isShown &&
            active(view.context)
        if (!canAnimate || parent == null) {
            r.fraction = if (show) 1f else 0f
            applyReveal(view, r, r.fraction, true)
            view.visibility = if (show) View.VISIBLE else View.GONE
            return
        }

        if (show) {
            val params = view.layoutParams
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT
            var side = 0
            if (params is ViewGroup.MarginLayoutParams) {
                side = params.leftMargin + params.rightMargin
            }
            val width = parent.width - parent.paddingLeft - parent.paddingRight - side
            view.visibility = View.VISIBLE
            view.measure(
                View.MeasureSpec.makeMeasureSpec(
                    Math.max(0, width),
                    View.MeasureSpec.EXACTLY
                ),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            r.full = view.measuredHeight
        } else if (r.fraction >= 1f) {
            r.full = view.height
        }
        if (r.full <= 0) {
            r.fraction = if (show) 1f else 0f
            applyReveal(view, r, r.fraction, true)
            view.visibility = if (show) View.VISIBLE else View.GONE
            return
        }

        val from = r.fraction
        val to = if (show) 1f else 0f
        if (from == to) {
            applyReveal(view, r, to, true)
            view.visibility = if (show) View.VISIBLE else View.GONE
            return
        }
        applyReveal(view, r, from, false)
        view.visibility = View.VISIBLE

        val animator = ValueAnimator.ofFloat(from, to)
        animator.startDelay = if (show) delay else 0L
        animator.duration = if (show) REVEAL_IN_MS else REVEAL_OUT_MS
        animator.interpolator = STANDARD
        val cancelled = booleanArrayOf(false)
        animator.addUpdateListener { animation ->
            r.fraction = animation.animatedValue as Float
            applyReveal(view, r, r.fraction, false)
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                cancelled[0] = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (cancelled[0]) {
                    return
                }
                r.animator = null
                r.fraction = to
                applyReveal(view, r, to, true)
                view.visibility = if (show) View.VISIBLE else View.GONE
            }
        })
        r.animator = animator
        animator.start()
    }

    private class Morph {
        var progress = 0f
        var iconShown = true
        var animator: ValueAnimator? = null
    }

    private class Reveal {
        var marginTop = 0
        var marginBottom = 0
        var full = 0
        var fraction = 0f
        var animator: ValueAnimator? = null
    }
}
