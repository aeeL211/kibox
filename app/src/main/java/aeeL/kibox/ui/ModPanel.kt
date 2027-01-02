package aeeL.kibox.ui

import aeeL.kibox.R
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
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
    private val title = context.label(tint = R.color.accent, medium = true)
    private val settings = KeyedColumn(context)
    private val remove = context.button(context.getString(R.string.mod_remove_all), danger = true) {
        confirmRemove()
    }

    override val view = context.column(
        context.panel(
            title, context.column(
                optional, version, progress.view, download, update,
                enabled.view, offHint, settings
            )
        ),
        remove
    )

    fun bind(page: GamePage, space: SpaceCard?, busy: Boolean) {
        val game = page.game
        val state = game.mod
        val installed = game.modInstalled
        val ready = !busy && !state.working

        title.text = space?.let { context.getString(R.string.mod_title, it.name) }
            ?: context.getString(R.string.mod_title_plain)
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
        settings.submit(
            items,
            { it.key + ":" + it.value.javaClass.simpleName },
            { if (it.value is SettingValue.Toggle) SwitchRow(context) else NumberRow(context, host.dialogs) }
        ) { row: Holder, setting ->
            when (val value = setting.value) {
                is SettingValue.Toggle -> (row as SwitchRow).bind(
                    setting.label,
                    listOfNotNull(
                        setting.description,
                        if (value.on == value.default) null else context.getString(
                            R.string.default_was,
                            context.getString(if (value.default) R.string.value_on else R.string.value_off)
                        )
                    ).joinToString("\n"),
                    value.on, ready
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
            context.getString(R.string.mod_remove_message, game.displayName) + " " +
                context.getString(R.string.mod_remove_scope),
            context.getString(R.string.mod_remove),
            danger = true
        ) {
            if (host.state().game?.game?.id == game.id) host.ifIdle { removeMod() }
        }
    }
}

private fun LinearLayout.asSettingRow() = apply {
    gravity = Gravity.CENTER_VERTICAL
    setBackgroundResource(R.drawable.bg_item)
    val p = context.dp(4)
    setPadding(p, p, p, p)
    minimumHeight = context.dp(56)
}

/** A whole-row switch, announced to screen readers as a Switch. */
class SwitchRow(private val context: Context) : Holder {
    private val title = context.label(medium = true)
    private val description = context.caption()
    private val toggle = TermSwitch(context)
    private var checked = false

    override val view = LinearLayout(context).asSettingRow().apply {
        addView(
            context.column(title, description),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(12) }
        )
        addView(toggle)
        isFocusable = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View, info: AccessibilityNodeInfo
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Switch::class.java.name
                info.isCheckable = true
                info.isChecked = checked
            }
        }
    }

    fun bind(
        label: String, detail: String?, on: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit
    ) {
        checked = on
        title.text = label
        description.show(!detail.isNullOrBlank())
        description.text = detail
        toggle.set(on)
        view.onTap { onToggle(!on) }
        view.enable(enabled)
    }
}

/** A floating picker when options exist, otherwise a −/+ stepper. */
class NumberRow(private val context: Context, private val dialogs: Dialogs) : Holder {
    private val title = context.label(medium = true)
    private val description = context.caption()
    private val amount = context.label(tint = R.color.accent, medium = true).apply {
        gravity = Gravity.CENTER
        minWidth = context.dp(56)
    }
    private var onSet: (Int) -> Unit = {}
    private var minusTo = 0
    private var plusTo = 0
    private var openPicker: () -> Unit = {}
    private val minus = context.square("−", "") { onSet(minusTo) }
    private val plus = context.square("+", "") { onSet(plusTo) }
    private val selector = context.button("") { openPicker() }

    override val view = LinearLayout(context).asSettingRow().apply {
        addView(
            context.column(title, description),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(8) }
        )
        addView(minus)
        addView(amount)
        addView(plus)
        addView(selector)
    }

    fun bind(
        setting: ModSettingValue, number: SettingValue.Number, enabled: Boolean,
        set: (Int) -> Unit
    ) {
        onSet = set
        title.text = setting.label
        val step = number.step.coerceAtLeast(1)
        val choosing = number.options.isNotEmpty()
        fun named(value: Int): String =
            if (choosing) number.options.getOrNull((value - number.min) / step) ?: value.toString()
            else number.unit?.let { context.getString(R.string.number_unit, value, it) }
                ?: value.toString()

        val detail = listOfNotNull(
            setting.description?.takeIf { it.isNotBlank() },
            if (number.value == number.default) null
            else context.getString(R.string.default_was, named(number.default))
        ).joinToString("\n")
        description.show(detail.isNotEmpty())
        description.text = detail

        minus.show(!choosing)
        amount.show(!choosing)
        plus.show(!choosing)
        selector.show(choosing)
        view.enable(true)
        if (choosing) {
            val current = named(number.value)
            selector.text = context.getString(R.string.selector_format, current)
            selector.contentDescription =
                context.getString(R.string.choice_description, setting.label, current)
            selector.enable(enabled)
            openPicker = { showOptions(setting, number, step) }
            return
        }
        amount.text = named(number.value)
        minusTo = stepDown(number.value, number.min, number.max, step)
        plusTo = stepUp(number.value, number.min, number.max, step)
        minus.contentDescription = context.getString(R.string.number_decrease, setting.label)
        plus.contentDescription = context.getString(R.string.number_increase, setting.label)
        minus.enable(enabled && number.value > number.min)
        plus.enable(enabled && number.value < number.max)
        amount.onTap {
            if (enabled && !choosing) {
                dialogs.number(setting.label, number.value, number.min, number.max, step) {
                    set(it)
                }
            }
        }
    }

    /** Per-option text comes from the optional string-array mod_option_desc_<key>. */
    private fun showOptions(setting: ModSettingValue, number: SettingValue.Number, step: Int) {
        val id = context.resources.getIdentifier(
            resourceName("mod_option_desc_", setting.key), "array", context.packageName
        )
        val details = if (id != 0) context.resources.getStringArray(id) else emptyArray<String>()
        dialogs.choose(
            setting.label, setting.description,
            number.options.mapIndexed { i, option ->
                val value = number.min + i * step
                Choice(
                    option, details.getOrNull(i),
                    enabled = value <= number.max, selected = value == number.value
                ) { onSet(value) }
            }
        )
    }
}
