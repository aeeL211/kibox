package aeeL.kibox.ui

import aeeL.kibox.R
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText

class Choice(
    val label: String,
    val detail: String? = null,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val danger: Boolean = false,
    val run: () -> Unit
)

/** At most one dialog at a time. Back dismisses it (platform behaviour). */
class Dialogs(private val context: Context) {

    private var dialog: AlertDialog? = null

    fun confirm(
        title: String, message: String, action: String, danger: Boolean = false,
        onConfirm: () -> Unit
    ) {
        val body = context.label(message)
        val builder = builder(title, body)
            .setPositiveButton(context.getString(R.string.action_format, action)) { _, _ -> onConfirm() }
        show(builder.create())
        if (danger) {
            dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(context.color(R.color.err))
        }
    }

    /** A floating list where every option can explain itself. */
    fun choose(title: String, detail: String?, choices: List<Choice>) {
        val list = context.column()
        if (!detail.isNullOrBlank()) list.addView(context.caption(detail))
        val picker = builder(title, list).create()
        for (choice in choices) {
            val head = context.label(
                if (choice.selected) "❯ ${choice.label}" else choice.label,
                tint = if (choice.danger) R.color.err else R.color.text, medium = true
            )
            val item = context.column(head)
            if (!choice.detail.isNullOrBlank()) item.addView(context.caption(choice.detail), context.spaced(4))
            item.setBackgroundResource(R.drawable.bg_row)
            val p = context.dp(12)
            item.setPadding(p, context.dp(4), p, p)
            item.minimumHeight = context.dp(56)
            item.isSelected = choice.selected
            item.isFocusable = true
            item.onTap {
                picker.dismiss()
                if (!choice.selected) choice.run()
            }
            item.enable(choice.enabled)
            list.addView(item, context.spaced())
        }
        show(picker)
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

    /** Direct numeric entry for a mod setting, validated against its schema. */
    fun number(
        title: String, initial: Int, minimum: Int, maximum: Int, step: Int,
        onValue: (Int) -> Unit
    ) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(initial.toString())
            setSelectAllOnFocus(true)
            setTextColor(context.color(R.color.text))
            setHintTextColor(context.color(R.color.text_dim))
        }
        val next = builder(title, input)
            .setPositiveButton(context.getString(R.string.action_format, "OK"), null)
            .create()
        show(next)
        next.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val value = input.text?.toString()?.trim()?.toIntOrNull()
            if (value == null || value !in minimum..maximum ||
                (value.toLong() - minimum.toLong()) % step.toLong() != 0L
            ) {
                input.error = context.getString(R.string.mod_setting_range, minimum, maximum)
                return@setOnClickListener
            }
            next.dismiss()
            onValue(value)
        }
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
            .setNegativeButton(context.getString(R.string.action_format, context.getString(R.string.cancel)), null)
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
