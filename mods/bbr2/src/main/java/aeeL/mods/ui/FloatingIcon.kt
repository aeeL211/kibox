/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 * Keep listeners as classes, not lambdas.
 */

package aeeL.mods.ui

import aeeL.mods.data.IconCache
import aeeL.mods.data.IconImage
import aeeL.mods.data.MenuBackend
import aeeL.mods.util.Log
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.util.Base64
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RelativeLayout

/** The draggable icon that is shown while the menu is collapsed. */
internal class FloatingIcon(
    private val context: Context,
    private val backend: MenuBackend,
    private val rootFrame: FrameLayout,
    private val expandedPanel: View,
    private val onOpen: Runnable
) {
    val container = RelativeLayout(context)
    var iconSizeDp = 45
    var iconAlpha = 1f
    var iconSource = ""
    private var iconPositionX = 0
    private var iconPositionY = 100
    private val defaultIconImage = ImageView(context)
    private val customIconImage = ImageView(context)
    private var iconDrawable: Drawable? = null
    private var installedIconSource: String? = null
    private var isCustomIconReady = false

    init {
        defaultIconImage.layoutParams =
            RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        defaultIconImage.layoutParams.height = dp(iconSizeDp.toFloat())
        defaultIconImage.layoutParams.width = dp(iconSizeDp.toFloat())
        defaultIconImage.setScaleType(ImageView.ScaleType.FIT_XY)
        val iconData: String? = backend.iconData()
        if (!iconData.isNullOrEmpty()) {
            val decode = Base64.decode(iconData, 0)
            defaultIconImage.setImageBitmap(BitmapFactory.decodeByteArray(decode, 0, decode.size))
        }
        defaultIconImage.contentDescription = "Buka menu"
        (defaultIconImage.layoutParams as ViewGroup.MarginLayoutParams).topMargin = dp(10f)
        defaultIconImage.setOnTouchListener(createDragTouchListener())
        defaultIconImage.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                onOpen.run()
            }
        })

        customIconImage.layoutParams =
            RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        customIconImage.layoutParams.height = dp(iconSizeDp.toFloat())
        customIconImage.layoutParams.width = dp(iconSizeDp.toFloat())
        (customIconImage.layoutParams as ViewGroup.MarginLayoutParams).topMargin = dp(10f)
        customIconImage.setScaleType(ImageView.ScaleType.FIT_CENTER)
        customIconImage.visibility = View.GONE
        customIconImage.setOnTouchListener(createDragTouchListener())
        customIconImage.setOnClickListener(object : View.OnClickListener {
            override fun onClick(view: View) {
                onOpen.run()
            }
        })

        container.addView(defaultIconImage)
        container.addView(customIconImage)
    }

    fun release() {
        installedIconSource = null
        releaseIcon()
    }

    fun applyIcon() {
        val side = dp(iconSizeDp.toFloat())
        for (icon in arrayOf<View>(defaultIconImage, customIconImage)) {
            val params = icon.layoutParams
            params.width = side
            params.height = side
            icon.layoutParams = params
        }
        container.alpha = iconAlpha
        container.background = Theme.iconFrame(context)
        container.setPadding(dp(4f), dp(4f), dp(4f), dp(6f))

        var source: String? = iconSource.trim()
        if (source.isNullOrEmpty()) {
            source = backend.iconSource()
        }
        if (source == null || source.length == 0) {
            installedIconSource = null
            releaseIcon()
            showIcon()
            return
        }

        if (source != installedIconSource) {
            installedIconSource = source
            releaseIcon()
            val target: String = source
            IconCache.loadIcon(
                context,
                target,
                object : IconCache.LoadListener {
                    override fun onLoaded(icon: Drawable) {
                        if (target != installedIconSource) {
                            return
                        }
                        iconDrawable = icon
                        customIconImage.setLayerType(
                            if (IconImage.needsSoftwareLayer(icon)) {
                                View.LAYER_TYPE_SOFTWARE
                            } else {
                                View.LAYER_TYPE_NONE
                            },
                            null
                        )
                        customIconImage.setImageDrawable(icon)
                        isCustomIconReady = true
                        showIcon()
                        setIconAnimation(isMenuCollapsed())
                    }

                    override fun onFailed() {
                        Log.d(TAG, "Icon failed to load, using the built-in icon")
                    }
                }
            )
        }
        showIcon()
    }
    private fun releaseIcon() {
        setIconAnimation(false)
        customIconImage.setImageDrawable(null)
        iconDrawable = null
        isCustomIconReady = false
    }
    private fun showIcon() {
        customIconImage.visibility = if (isCustomIconReady) View.VISIBLE else View.GONE
        defaultIconImage.visibility = if (isCustomIconReady) View.GONE else View.VISIBLE
    }
    fun setIconAnimation(run: Boolean) {
        if (iconDrawable != null) {
            IconImage.setAnimationRunning(iconDrawable, run)
        }
    }
    fun createDragTouchListener(): View.OnTouchListener {
        val thresholdDrag = ViewConfiguration.get(context).scaledTouchSlop
        return object : View.OnTouchListener {
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var initialX = 0
            private var initialY = 0
            private var moved = false
            private var iconTouched = false

            override fun onTouch(view: View, motionEvent: MotionEvent): Boolean {
                val action = motionEvent.actionMasked
                return when (action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = iconPositionX
                        initialY = iconPositionY
                        initialTouchX = motionEvent.rawX
                        initialTouchY = motionEvent.rawY
                        moved = false
                        iconTouched = isMenuCollapsed()
                        if (iconTouched) {
                            pressIcon(true)
                        }
                        true
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (iconTouched) {
                            iconTouched = false
                            pressIcon(false)
                        } else if (moved) {
                            container.animate().cancel()
                            container.alpha = iconAlpha
                            container.scaleX = 1f
                            container.scaleY = 1f
                        }
                        expandedPanel.alpha = 1f
                        if (moved) {
                            saveIconPosition()
                        } else if (action == MotionEvent.ACTION_UP && isMenuCollapsed()) {
                            onOpen.run()
                        }
                        true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = motionEvent.rawX - initialTouchX
                        val dy = motionEvent.rawY - initialTouchY
                        if (!moved &&
                            Math.abs(
                                dx
                            ) < thresholdDrag &&
                            Math.abs(dy) < thresholdDrag
                        ) {
                            return true
                        }
                        if (!moved) {
                            iconTouched = false
                            container.animate().cancel()
                            container.scaleX = 1f
                            container.scaleY = 1f
                        }
                        moved = true
                        expandedPanel.alpha = 0.5f
                        container.alpha = 0.5f
                        val bounds = menuBounds()
                        iconPositionX = clamp(
                            initialX + dx.toInt(),
                            bounds[0],
                            bounds[2] - rootFrame.width
                        )
                        iconPositionY = clamp(
                            initialY + dy.toInt(),
                            bounds[1],
                            bounds[3] - rootFrame.height
                        )
                        applyIconPosition()
                        true
                    }

                    else -> false
                }
            }
        }
    }
    private fun pressIcon(down: Boolean) {
        container.animate().cancel()
        val alpha = if (down) 1f else iconAlpha
        val scale = if (down) ICON_PRESS_SCALE else 1f
        if (!Transition.active(context)) {
            container.alpha = alpha
            container.scaleX = scale
            container.scaleY = scale
            return
        }
        container.animate().alpha(alpha).scaleX(scale).scaleY(scale).setStartDelay(0L)
            .setDuration(if (down) ICON_TOUCH_IN_MS else ICON_TOUCH_OUT_MS)
            .setInterpolator(if (down) Transition.EASE_OUT else Transition.STANDARD)
            .start()
    }
    fun restoreIconPosition() {
        val bounds = menuBounds()
        val size = dp(iconSizeDp.toFloat())
        iconPositionX = clamp(
            backend.iconPositionX(iconPositionX),
            bounds[0],
            bounds[2] - size
        )
        iconPositionY = clamp(
            backend.iconPositionY(iconPositionY),
            bounds[1],
            bounds[3] - size
        )
    }
    private fun menuBounds(): IntArray {
        val dm: DisplayMetrics = context.resources.displayMetrics
        val parent = rootFrame.parent as? ViewGroup
        val left = parent?.paddingLeft ?: 0
        val top = parent?.paddingTop ?: 0
        val right = if (parent != null && parent.width > 0) {
            parent.width - parent.paddingRight
        } else {
            dm.widthPixels
        }
        val bottom = if (parent != null && parent.height > 0) {
            parent.height - parent.paddingBottom
        } else {
            dm.heightPixels
        }
        return intArrayOf(left, top, Math.max(left, right), Math.max(top, bottom))
    }
    private fun saveIconPosition() {
        backend.saveIconPosition(iconPositionX, iconPositionY)
    }
    fun applyIconPosition() {
        val params = rootFrame.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        params.leftMargin = iconPositionX
        params.topMargin = iconPositionY
        rootFrame.layoutParams = params
    }
    private fun clamp(value: Int, min: Int, max: Int): Int =
        Math.max(min, Math.min(Math.max(min, max), value))

    private fun isMenuCollapsed(): Boolean = expandedPanel.visibility != View.VISIBLE

    private fun dp(value: Float): Int = Theme.dp(context, value).toInt()

    private companion object {
        const val TAG = "FloatingIcon"
        const val ICON_TOUCH_IN_MS = 70L
        const val ICON_TOUCH_OUT_MS = 200L
        const val ICON_PRESS_SCALE = 0.92f
    }
}
