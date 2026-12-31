package aeeL.kibox.ui

import aeeL.kibox.R
import android.app.AlertDialog
import android.content.Context

/** At most one dialog at a time. Back dismisses it (platform behaviour). */
class Dialogs(private val context: Context) {

    private var dialog: AlertDialog? = null

    fun confirm(title: String, message: String, action: String, onConfirm: () -> Unit) {
        val body = context.label(message)
        val builder = builder(title, body)
            .setPositiveButton(action) { _, _ -> onConfirm() }
        show(builder.create())
    }

    fun <T> pick(title: String, options: List<T>, name: (T) -> String, onPick: (T) -> Unit) {
        val list = context.column()
        val picker = builder(title, list).create()
        for (option in options) {
            val item = context.button(name(option)) {
                picker.dismiss()
                onPick(option)
            }
            list.addView(item, context.spaced())
        }
        show(picker)
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    private fun builder(title: String, body: android.view.View): AlertDialog.Builder {
        val pad = context.dp(24)
        val heading = context.label(title, R.style.Term_Text_Title, medium = true).apply {
            setPadding(pad, pad, pad, context.dp(8))
        }
        body.setPadding(pad, context.dp(8), pad, context.dp(8))
        return AlertDialog.Builder(context)
            .setCustomTitle(heading)
            .setView(context.scrolling(body))
            .setNegativeButton(R.string.cancel, null)
    }

    private fun show(next: AlertDialog) {
        dismiss()
        dialog = next
        next.show()
        for (which in intArrayOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE)) {
            next.getButton(which)?.apply {
                typeface = Fonts.medium(this@Dialogs.context)
                isAllCaps = false
                minHeight = this@Dialogs.context.dp(48)
            }
        }
    }
}
