/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 */

package aeeL.mods.ui

import android.view.View
import android.view.ViewGroup

object Motion {
    const val PUSH_IN_MS = 300L
    const val PUSH_OUT_MS = 190L
    private const val PUSH_IN_DELAY_MS = 40L

    private const val PUSH_IN_FRACTION = 0.28f
    private const val PUSH_OUT_FRACTION = 0.14f

    private const val LEAVE_MS = 110L
    private const val LEAVE_SHIFT_DP = 10f

    private const val CASCADE_STEP_MS = 24L
    private const val CASCADE_MS = 240L
    private const val CASCADE_MAX = 8
    private const val CASCADE_SHIFT_DP = 14f

    private const val RAIL_IN_MS = 260L
    private const val RAIL_OUT_MS = 160L
    private const val RAIL_IN_DELAY_MS = 80L
    private const val RAIL_SHIFT_DP = 22f

    private fun dp(view: View, value: Float): Float = value * view.resources.displayMetrics.density

    @JvmStatic
    fun push(outgoing: View, incoming: View, forward: Boolean, end: Runnable?) {
        outgoing.animate().cancel()
        incoming.animate().cancel()
        Transition.cancelWaiting(outgoing)

        val parent = incoming.parent as? View
        if (parent == null || parent.width == 0 || !Transition.active(incoming.context)) {
            outgoing.visibility = View.GONE
            outgoing.alpha = 1f
            outgoing.translationX = 0f
            incoming.visibility = View.VISIBLE
            incoming.alpha = 1f
            incoming.translationX = 0f
            if (end != null) {
                end.run()
            }
            return
        }

        val width = parent.width.toFloat()
        val side = if (forward) 1f else -1f
        val outTo = -side * width * PUSH_OUT_FRACTION
        incoming.alpha = 0f
        incoming.translationX = side * width * PUSH_IN_FRACTION
        incoming.visibility = View.VISIBLE

        Transition.startWhenDrawn(
            incoming,
            Runnable {
                outgoing.animate().alpha(0f).translationX(outTo).setStartDelay(0L)
                    .setDuration(PUSH_OUT_MS).setInterpolator(Transition.EASE_IN).withLayer()
                    .withEndAction(
                        Runnable {
                            outgoing.visibility = View.GONE
                            outgoing.alpha = 1f
                            outgoing.translationX = 0f
                        }
                    ).start()
                incoming.animate().alpha(1f).translationX(0f).setStartDelay(PUSH_IN_DELAY_MS)
                    .setDuration(PUSH_IN_MS).setInterpolator(Transition.EASE_OUT).withLayer()
                    .withEndAction(
                        Runnable {
                            if (end != null) {
                                end.run()
                            }
                        }
                    ).start()
            }
        )
    }

    @JvmStatic
    fun exitThen(view: View, down: Boolean, change: Runnable) {
        view.animate().cancel()
        Transition.cancelWaiting(view)
        if (!Transition.active(view.context)) {
            change.run()
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        val shift = dp(view, LEAVE_SHIFT_DP)
        view.animate().alpha(0f).translationY(if (down) -shift else shift).setStartDelay(0L)
            .setDuration(LEAVE_MS).setInterpolator(Transition.EASE_IN).withLayer()
            .withEndAction(
                Runnable {
                    change.run()
                    view.translationY = 0f
                    view.alpha = 1f
                }
            ).start()
    }

    @JvmStatic
    fun cascade(page: ViewGroup?, down: Boolean) {
        if (page == null || !Transition.active(page.context)) {
            return
        }
        val rows = ArrayList<View>(CASCADE_MAX)
        var count = 0
        val shift = dp(page, CASCADE_SHIFT_DP) * (if (down) 1f else -1f)
        for (i in 0 until page.childCount) {
            if (count >= CASCADE_MAX) {
                break
            }
            val row = page.getChildAt(i)
            if (row.visibility == View.GONE) {
                continue
            }
            row.animate().cancel()
            row.alpha = 0f
            row.translationY = shift
            rows.add(row)
            count++
        }
        if (count == 0) {
            return
        }
        val total = count
        Transition.startWhenDrawn(
            page,
            Runnable {
                for (i in 0 until total) {
                    rows[i].animate().alpha(1f).translationY(0f)
                        .setStartDelay(i * CASCADE_STEP_MS)
                        .setDuration(CASCADE_MS).setInterpolator(Transition.EASE_OUT).start()
                }
            }
        )
    }

    @JvmStatic
    fun railShow(rail: View, show: Boolean, animate: Boolean) {
        rail.animate().cancel()
        val hiddenX = -dp(rail, RAIL_SHIFT_DP)
        val host = rail.parent as? View
        val canAnimate = animate &&
            host != null &&
            host.isShown &&
            Transition.active(rail.context)
        if (!canAnimate) {
            rail.visibility = if (show) View.VISIBLE else View.INVISIBLE
            rail.alpha = if (show) 1f else 0f
            rail.translationX = if (show) 0f else hiddenX
            return
        }
        if (show) {
            rail.visibility = View.VISIBLE
            rail.animate().alpha(1f).translationX(0f).setStartDelay(RAIL_IN_DELAY_MS)
                .setDuration(RAIL_IN_MS).setInterpolator(Transition.EASE_OUT).start()
        } else {
            rail.animate().alpha(0f).translationX(hiddenX).setStartDelay(0L)
                .setDuration(RAIL_OUT_MS).setInterpolator(Transition.EASE_IN)
                .withEndAction(
                    Runnable {
                        rail.visibility = View.INVISIBLE
                    }
                ).start()
        }
    }
}
