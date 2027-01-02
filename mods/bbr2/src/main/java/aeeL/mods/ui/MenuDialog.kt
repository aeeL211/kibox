/*
 * Seluruh kode ditulis oleh Claude Sonnet 5.5 dan diperbarui oleh Claude Sonnet 5.6
 * Prompter: Febrian
 * Terakhir diedit: Rabu, 23 Desember 2026, 13.08 WIB
 */

package aeeL.mods.ui

import aeeL.mods.domain.FeatureExplanation
import aeeL.mods.util.Log
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.Html
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.method.DigitsKeyListener
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MenuDialog(private val context: Context) {
    companion object {
        private const val TAG = "Dialog"

        private const val MAX_WIDTH_DP = 340f
        private const val SCREEN_MARGIN_DP = 16f

        private const val DIM = 0.5f
        private const val TEXT_MESSAGE_SP = Theme.ROW_SP

        private val MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT
        private val WRAP_CONTENT = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    interface TextListener {
        fun onTextEntered(text: String)
    }

    class DialogAction(label: String?, action: Runnable?) {
        @JvmField
        val label: String = if (label == null) "" else label

        @JvmField
        val action: Runnable? = action
    }

    class ShownDialog(@JvmField val dialog: Dialog) {
        @JvmField
        var positiveButton: Button? = null

        @JvmField
        var neutralButton: Button? = null

        @JvmField
        var negativeButton: Button? = null
    }

    private inner class GameDialog(context: Context, theme: Int) : Dialog(context, theme) {
        private var animatedRoot: View? = null
        private var closing = false

        fun setAnimatedRoot(root: View?) {
            animatedRoot = root
        }

        fun isClosing(): Boolean = closing

        override fun dismiss() {
            if (closing) {
                return
            }
            closing = true
            val root = animatedRoot
            val outer = this@MenuDialog
            if (root == null || !isShowing || !Transition.active(outer.context)) {
                superDismiss()
                return
            }
            Transition.dim(window, DIM, 0f)
            Transition.exit(
                root,
                Transition.EXIT_SCALE,
                Runnable {
                    superDismiss()
                }
            )
        }

        fun dismissNow() {
            closing = true
            val root = animatedRoot
            if (root != null) {
                root.animate().cancel()
            }
            superDismiss()
        }

        private fun superDismiss() {
            try {
                super.dismiss()
            } catch (t: Throwable) {
                Log.d(TAG, "Failed to close dialog", t)
            }
        }
    }

    private var windowContext: Context = context
    private var currentDialog: GameDialog? = null

    fun setWindowContext(context: Context) {
        this.windowContext = context
    }

    fun close() {
        val dialog = currentDialog
        currentDialog = null
        if (dialog != null && dialog.isShowing) {
            dialog.dismissNow()
        }
    }

    fun showExplanation(featureNumber: Int, featureName: String) {
        show(
            Html.fromHtml(featureName, Html.FROM_HTML_MODE_LEGACY),
            FeatureExplanation.textFor(featureNumber, featureName),
            null,
            null,
            DialogAction("Mengerti", null),
            null,
            null,
            true
        )
    }

    fun showInput(
        title: String?,
        hint: String?,
        initial: String?,
        numbersOnly: Boolean,
        maxLength: Int,
        positiveListener: TextListener,
        neutralLabel: String?,
        neutralAction: Runnable?
    ) {
        val inputField = EditText(context)
        inputField.setTextColor(Theme.TEXT)
        inputField.setTextSize(Theme.ROW_SP)
        inputField.setHintTextColor(Theme.MUTED)
        inputField.background = Theme.dialogInput(context)
        inputField.minHeight = dp(Theme.TARGET_DP)
        inputField.setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
        inputField.setSingleLine(true)
        inputField.imeOptions = EditorInfo.IME_ACTION_DONE
        if (numbersOnly) {
            inputField.inputType = InputType.TYPE_CLASS_NUMBER
            inputField.keyListener = DigitsKeyListener.getInstance("0123456789-")
        }
        if (maxLength > 0) {
            inputField.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(maxLength))
        }
        if (initial != null && initial.isNotEmpty()) {
            inputField.setText(initial)
            if (numbersOnly) {
                inputField.selectAll()
            } else {
                inputField.setSelection(
                    inputField.length()
                )
            }
        }

        val content = LinearLayout(context)
        content.orientation = LinearLayout.VERTICAL
        if (hint != null && hint.isNotEmpty()) {
            val caption = Theme.createText(context, hint, Theme.DESC_SP, Theme.MUTED)
            caption.setPadding(dp(2f), 0, dp(2f), dp(6f))
            content.addView(caption, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        content.addView(inputField, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val shown = arrayOfNulls<ShownDialog>(1)
        inputField.setOnEditorActionListener(object : TextView.OnEditorActionListener {
            override fun onEditorAction(v: TextView, actionId: Int, event: KeyEvent?): Boolean {
                val target = shown[0]?.positiveButton
                if (actionId == EditorInfo.IME_ACTION_DONE && target != null) {
                    target.performClick()
                    return true
                }
                return false
            }
        })

        val positiveAction = DialogAction(
            "OK",
            Runnable {
                positiveListener.onTextEntered(inputField.text.toString())
            }
        )
        val neutralActionButton = if (neutralLabel != null && neutralAction != null) {
            DialogAction(neutralLabel, neutralAction)
        } else {
            null
        }
        shown[0] = show(
            title,
            null,
            content,
            inputField,
            positiveAction,
            neutralActionButton,
            DialogAction("Batal", null),
            false
        )
    }

    fun show(
        title: CharSequence?,
        message: CharSequence?,
        content: View?,
        focusField: EditText?,
        positiveAction: DialogAction?,
        neutralAction: DialogAction?,
        negativeAction: DialogAction?,
        closeOnOutsideTap: Boolean
    ): ShownDialog? {
        close()

        val dialog = GameDialog(windowContext, android.R.style.Theme_DeviceDefault_Dialog)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val result = ShownDialog(dialog)

        val metrics = context.resources.displayMetrics
        val width = Math.min(dp(MAX_WIDTH_DP), metrics.widthPixels - 2 * dp(SCREEN_MARGIN_DP))
        val availablePx = availableHeight(metrics)

        val root = LinearLayout(context)
        root.orientation = LinearLayout.VERTICAL
        root.background = Theme.panel(context)
        root.setPadding(
            dp(Theme.FRAME_SIDE_DP),
            dp(Theme.FRAME_DP),
            dp(Theme.FRAME_SIDE_DP),
            dp(Theme.FRAME_DP)
        )

        val header = Theme.createText(
            context,
            if (title == null) "" else title,
            Theme.SECTION_SP,
            Theme.TITLE_TEXT
        )
        header.gravity = Gravity.CENTER
        header.maxLines = 2
        header.ellipsize = TextUtils.TruncateAt.END
        header.minHeight = dp(Theme.TARGET_DP)
        header.setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
        val headerBar = android.widget.FrameLayout(context)
        headerBar.background = Theme.header(context)
        headerBar.addView(header, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (negativeAction != null || closeOnOutsideTap) {
            header.setPadding(dp(46f), dp(8f), dp(46f), dp(8f))
            val cross = Theme.createText(context, "X", Theme.SECTION_SP, Theme.TITLE_TEXT)
            cross.gravity = Gravity.CENTER
            cross.background = Theme.closeButton(context)
            cross.contentDescription = "Tutup"
            cross.setOnClickListener(object : View.OnClickListener {
                override fun onClick(view: View) {
                    dialog.dismiss()
                }
            })
            val spot = android.widget.FrameLayout.LayoutParams(
                dp(34f), dp(34f), Gravity.END or Gravity.CENTER_VERTICAL
            )
            spot.rightMargin = dp(6f)
            headerBar.addView(cross, spot)
        }
        root.addView(headerBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val topEdge = Theme.WavyEdge(context, Theme.HEADER, true)
        topEdge.background = Theme.body(context)
        root.addView(topEdge, LinearLayout.LayoutParams(MATCH_PARENT, dp(5f)))

        val body = LinearLayout(context)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(14f), dp(8f), dp(14f), dp(12f))
        body.background = Theme.badge(context, Theme.ROW)
        if (message != null && message.isNotEmpty()) {
            val text = Theme.createText(context, message, TEXT_MESSAGE_SP, Theme.TEXT)
            text.setLineSpacing(dp(2f).toFloat(), 1f)
            body.addView(text, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        if (content != null) {
            body.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        val scroll = MaxHeightScrollView(context)
        scroll.background = Theme.body(context)
        Theme.scrollbarStyle(context, scroll)
        scroll.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
        scroll.addView(body, ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val bottomEdge = Theme.WavyEdge(context, Theme.FOOTER, false)
        bottomEdge.background = Theme.body(context)
        root.addView(bottomEdge, LinearLayout.LayoutParams(MATCH_PARENT, dp(5f)))

        val footer = LinearLayout(context)
        footer.orientation = LinearLayout.HORIZONTAL
        footer.background = Theme.footer(context)
        footer.setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        result.negativeButton = addActionButton(footer, dialog, negativeAction, false)
        result.neutralButton = addActionButton(footer, dialog, neutralAction, false)
        result.positiveButton = addActionButton(footer, dialog, positiveAction, true)
        root.addView(footer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        Theme.applyFont(root)
        if (Transition.active(context)) {
            root.scaleX = 0.8f
            root.scaleY = 0.8f
            root.post(Runnable {
                root.animate().scaleX(1f).scaleY(1f).setDuration(220L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
            })
        }

        val widthSpec = View.MeasureSpec.makeMeasureSpec(
            width - 2 * dp(Theme.FRAME_SIDE_DP),
            View.MeasureSpec.EXACTLY
        )
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        header.measure(widthSpec, heightSpec)
        footer.measure(widthSpec, heightSpec)
        val chrome = 2 * dp(Theme.FRAME_DP) + header.measuredHeight +
            2 * dp(5f) + footer.measuredHeight
        scroll.maxHeightPx = Math.max(dp(96f), availablePx - chrome)
        dialog.setContentView(root, ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        dialog.setCanceledOnTouchOutside(closeOnOutsideTap)
        dialog.setAnimatedRoot(root)

        val window = dialog.window
        if (window != null) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setLayout(width, WRAP_CONTENT)
            window.setGravity(Gravity.CENTER)
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(if (Transition.active(context)) 0f else DIM)
            if (focusField != null) {
                window.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                        or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                )
            }
        }

        try {
            dialog.show()
        } catch (t: Throwable) {
            Log.d(TAG, "Failed to show dialog", t)
            return null
        }
        currentDialog = dialog
        fitToWindow(dialog, root, scroll, chrome)
        Transition.enter(root, Transition.ENTER_SCALE)
        Transition.dim(window, 0f, DIM)
        if (focusField != null) {
            showKeyboard(focusField)
        }
        return result
    }

    private fun addActionButton(
        footer: LinearLayout,
        dialog: GameDialog,
        action: DialogAction?,
        isPrimary: Boolean
    ): Button? {
        if (action == null) {
            return null
        }

        val view = Button(context)
        view.text = action.label
        view.setTextColor(Theme.TITLE_TEXT)
        view.setTextSize(Theme.ROW_SP)
        view.typeface = Theme.font(context)
        view.isAllCaps = false
        view.setSingleLine(true)
        view.ellipsize = TextUtils.TruncateAt.END
        view.gravity = Gravity.CENTER
        view.background = if (isPrimary) Theme.mainButton(context) else Theme.pressButton(context)
        view.minWidth = 0
        view.minimumWidth = 0
        view.minHeight = dp(Theme.TARGET_DP)
        view.minimumHeight = dp(Theme.TARGET_DP)
        view.setPadding(dp(8f), 0, dp(8f), 0)
        view.stateListAnimator = null
        view.elevation = 0f
        view.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                if (dialog.isClosing()) {
                    return
                }
                try {
                    val run = action.action
                    if (run != null) {
                        run.run()
                    }
                } finally {
                    dialog.dismiss()
                }
            }
        })
        Press.attach(view, view, 0f, 0f, Theme.RADIUS_BUTTON)

        val params = LinearLayout.LayoutParams(0, dp(Theme.TARGET_DP), 1f)
        if (footer.childCount > 0) {
            params.leftMargin = dp(6f)
        }
        footer.addView(view, params)
        return view
    }

    private fun fitToWindow(dialog: Dialog, root: View, scroll: MaxHeightScrollView, chrome: Int) {
        val window = dialog.window ?: return
        window.decorView.post(
            Runnable {
                val decor = dialog.window?.decorView ?: return@Runnable
                if (!dialog.isShowing || root.height <= 0) {
                    return@Runnable
                }
                val frame = Rect()
                decor.getWindowVisibleDisplayFrame(frame)
                val location = IntArray(2)
                root.getLocationOnScreen(location)
                val maxWidth = frame.width() - 2 * dp(SCREEN_MARGIN_DP)
                if (maxWidth > 0 && root.width > maxWidth) {
                    window.setLayout(maxWidth, window.attributes.height)
                    root.requestLayout()
                }
                val room = frame.bottom - location[1] - dp(6f)
                if (room <= 0) {
                    return@Runnable
                }
                val total = if (location[1] > frame.top + dp(4f)) {
                    2 * room - root.height
                } else {
                    room
                }
                val body = total - chrome
                if (body < scroll.maxHeightPx) {
                    scroll.maxHeightPx = Math.max(dp(96f), body)
                    root.requestLayout()
                }
            }
        )
    }

    private fun showKeyboard(field: EditText) {
        field.requestFocus()
        field.post(
            Runnable {
                val imm = windowContext.getSystemService(Context.INPUT_METHOD_SERVICE)
                    as? InputMethodManager
                if (imm != null) {
                    imm.showSoftInput(field, 0)
                }
            }
        )
    }

    private class MaxHeightScrollView(context: Context) : ScrollView(context) {
        var maxHeightPx = 0

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val remaining = if (View.MeasureSpec.getMode(heightMeasureSpec)
                == View.MeasureSpec.UNSPECIFIED
            ) {
                maxHeightPx
            } else {
                Math.min(maxHeightPx, View.MeasureSpec.getSize(heightMeasureSpec))
            }
            super.onMeasure(
                widthMeasureSpec,
                View.MeasureSpec.makeMeasureSpec(remaining, View.MeasureSpec.AT_MOST)
            )
        }
    }

    private fun availableHeight(metrics: DisplayMetrics): Int {
        var height = metrics.heightPixels
        var insets = dp(48f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val manager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (manager != null) {
                val windowMetrics = manager.currentWindowMetrics
                height = windowMetrics.bounds.height()
                val windowInsets = windowMetrics.windowInsets
                val types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                insets = windowInsets.getInsets(types).top + windowInsets.getInsets(types).bottom
            }
        }
        return height - insets - 2 * dp(SCREEN_MARGIN_DP)
    }

    private fun dp(value: Float): Int = Theme.dp(context, value).toInt()
}
