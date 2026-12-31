package aeeL.kibox.ui

import aeeL.kibox.R
import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch

/** Download, update, removal, per-space switch and schema-driven settings. */
class ModPanel(private val host: ScreenHost) : Holder {
    private val context = host.context
    private val optional =
        context.label(context.getString(R.string.mod_optional), tint = R.color.text_dim)
    private val version = context.label(medium = true)
    private val progress = PackageProgress(context)
    private val download = context.button(context.getString(R.string.mod_download)) {
        host.ifIdle { downloadMod() }
    }
    private val update = context.button(context.getString(R.string.update)) {
        host.ifIdle { updateMod() }
    }
    private val enabled = SwitchRow(context)
    private val offHint =
        context.label(context.getString(R.string.mod_off_hint), tint = R.color.warn)
    private val settingsHeader = context.section(R.string.section_settings)
    private val settings = KeyedColumn(context)
    private val remove = context.button(context.getString(R.string.mod_remove), danger = true) {
        confirmRemove()
    }

    override val view = context.column(
        optional, version, progress.view, download, update,
        enabled.view, offHint, settingsHeader, settings, remove
    )

    fun bind(page: GamePage, space: SpaceCard?, busy: Boolean) {
        val game = page.game
        val state = game.mod
        val installed = game.modInstalled
        val ready = !busy && !state.working

        optional.show(!installed)
        version.show(installed)
        version.text = context.lines(
            context.modStatus(
                game.copy(mod = PackageState.Idle, updateAvailable = false)
            ),
            *(if (game.updateAvailable && game.modLatestVersionName != null) arrayOf(
                context.getString(R.string.new_version, game.modLatestVersionName) to R.color.warn
            ) else emptyArray())
        )
        progress.bind(state, busy) {
            host.ifIdle { if (installed) updateMod() else downloadMod() }
        }
        download.show(state is PackageState.NotInstalled)
        download.enable(!busy)
        update.show(state is PackageState.Idle && game.updateAvailable)
        update.enable(!busy)

        enabled.view.show(installed && space != null)
        if (space != null) {
            enabled.bind(
                context.getString(R.string.mod_in_space, space.name), null, page.modEnabled, ready
            ) { on -> host.ifIdle { setModEnabled(on) } }
        }
        offHint.show(installed && space != null && !page.modEnabled)

        val items = if (installed && space != null) page.modSettings else emptyList()
        settingsHeader.show(items.isNotEmpty())
        settings.submit(
            items,
            { it.key + ":" + it.value.javaClass.simpleName },
            { if (it.value is SettingValue.Toggle) SwitchRow(context) else NumberRow(context) }
        ) { row: Holder, setting ->
            when (val value = setting.value) {
                is SettingValue.Toggle -> (row as SwitchRow).bind(
                    setting.label, setting.description, value.on, ready
                ) { on -> host.ifIdle { setModSetting(setting.key, value.copy(on = on)) } }
                is SettingValue.Number -> (row as NumberRow).bind(setting, value, ready) { next ->
                    host.ifIdle { setModSetting(setting.key, value.copy(value = next)) }
                }
            }
        }
        remove.show(installed)
        remove.enable(ready)
    }

    private fun confirmRemove() {
        val game = host.state().game?.game ?: return
        host.dialogs.confirm(
            context.getString(R.string.mod_remove_title),
            context.getString(R.string.mod_remove_message, game.displayName),
            context.getString(R.string.mod_remove)
        ) {
            if (host.state().game?.game?.id == game.id) host.ifIdle { removeMod() }
        }
    }
}

private fun Context.settingBox(vararg children: View) = column(*children).apply {
    setBackgroundResource(R.drawable.bg_row)
    val p = context.dp(12)
    setPadding(p, context.dp(4), p, p)
    minimumHeight = context.dp(56)
}

/** A whole-row switch, announced to screen readers as a Switch. */
class SwitchRow(private val context: Context) : Holder {
    private val title = context.label(medium = true)
    private val state = context.label(medium = true)
    private val description = context.caption()
    private var checked = false

    private val head = LinearLayout(context).apply {
        addView(title, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(8) })
        addView(state)
    }
    override val view = context.settingBox(head, description).apply {
        isFocusable = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View, info: AccessibilityNodeInfo
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Switch::class.java.name
                info.isCheckable = true
                info.setChecked(checked)
            }
        }
    }

    fun bind(
        label: String, detail: String?, on: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit
    ) {
        checked = on
        title.text = label
        state.text = context.getString(if (on) R.string.on else R.string.off)
        state.setTextColor(context.color(if (on) R.color.ok else R.color.text_dim))
        description.show(!detail.isNullOrBlank())
        description.text = detail
        view.onTap { onToggle(!on) }
        view.enable(enabled)
    }
}

/** Choice chips when options exist, otherwise a −/+ stepper. */
class NumberRow(private val context: Context) : Holder {
    private val title = context.label(medium = true)
    private val description = context.caption()
    private val amount = context.label(tint = R.color.accent, medium = true).apply {
        gravity = android.view.Gravity.CENTER
    }
    private var onSet: (Int) -> Unit = {}
    private var minusTo = 0
    private var plusTo = 0
    private val minus = context.button("−") { onSet(minusTo) }
    private val plus = context.button("+") { onSet(plusTo) }
    private val stepper = LinearLayout(context).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(minus, LinearLayout.LayoutParams(context.dp(72), -2))
        addView(amount, LinearLayout.LayoutParams(0, -2, 1f))
        addView(plus, LinearLayout.LayoutParams(context.dp(72), -2))
    }
    private val choices = LinearLayout(context)
    private var shownOptions: List<String> = emptyList()
    override val view = context.settingBox(title, description, stepper, choices)

    fun bind(
        setting: ModSettingValue, number: SettingValue.Number, enabled: Boolean,
        set: (Int) -> Unit
    ) {
        onSet = set
        title.text = setting.label
        description.show(!setting.description.isNullOrBlank())
        description.text = setting.description
        val step = number.step.coerceAtLeast(1)
        val hasOptions = number.options.isNotEmpty()
        stepper.show(!hasOptions)
        choices.show(hasOptions)
        if (hasOptions) {
            bindChoices(setting.label, number, step, enabled)
            return
        }
        amount.text = number.unit
            ?.let { context.getString(R.string.number_unit, number.value, it) }
            ?: number.value.toString()
        // Steps stay on the grid that starts at min, even when max is off it.
        minusTo = (number.min + Math.floorDiv(number.value - number.min - 1, step) * step)
            .coerceIn(number.min, number.max)
        plusTo = (number.min + (Math.floorDiv(number.value - number.min, step) + 1) * step)
            .coerceIn(number.min, number.max)
        minus.contentDescription = context.getString(R.string.number_decrease, setting.label)
        plus.contentDescription = context.getString(R.string.number_increase, setting.label)
        minus.enable(enabled && number.value > number.min)
        plus.enable(enabled && number.value < number.max)
    }

    private fun bindChoices(
        label: String, number: SettingValue.Number, step: Int, enabled: Boolean
    ) {
        if (shownOptions != number.options) {
            shownOptions = number.options
            val stacked = number.options.size > 3
            choices.orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            choices.removeAllViews()
            number.options.forEachIndexed { i, _ ->
                val params = if (stacked) context.spaced(4)
                else LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (i > 0) marginStart = context.dp(8)
                }
                choices.addView(context.button("") {}, params)
            }
        }
        number.options.forEachIndexed { i, option ->
            val value = number.min + i * step
            val on = value == number.value
            val chip = choices.getChildAt(i) as Button
            chip.setBackgroundResource(R.drawable.bg_row)
            chip.text = if (on) "❯ $option" else option
            chip.contentDescription = context.getString(R.string.choice_description, label, option)
            chip.isSelected = on
            chip.onTap { if (!on) onSet(value) }
            chip.enable(enabled && value <= number.max)
        }
    }
}
