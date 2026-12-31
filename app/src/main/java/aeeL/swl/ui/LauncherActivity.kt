package aeeL.swl.ui

import aeeL.swl.R
import aeeL.swl.container.*
import aeeL.swl.game.Game
import aeeL.swl.ui.SpacesViewModel.Mode
import aeeL.swl.ui.SpacesViewModel.Tone
import aeeL.swl.ui.SpacesViewModel.Ui
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.Formatter
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.Log
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.*
import androidx.lifecycle.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Terminal panel: header and status line, a selectable list of spaces, and one
 * primary action. Header, status, button and scan views are taken from
 * activity_launcher.xml so the original look carries over unchanged.
 */
class LauncherActivity : ComponentActivity() {

    private val game = Game.current
    private lateinit var model: SpacesViewModel
    private lateinit var marker: TextView
    private lateinit var status: TextView
    private lateinit var primary: Button
    private lateinit var scan: View
    private lateinit var gear: TextView
    private lateinit var panes: View
    private lateinit var page: LinearLayout
    private lateinit var pageScroll: ScrollView
    private lateinit var list: LinearLayout
    private lateinit var footer: LinearLayout
    private lateinit var spinner: GlyphSpinner
    private var cursor: BlinkingCursor? = null
    private var log: TextView? = null
    private var ink = 0
    private val binds = mutableListOf<(Ui, SpaceInfo) -> Unit>()
    private val modBinds = mutableListOf<(ModSettings) -> Unit>()
    private var current = DEFAULT_SPACE_ID
    private var wide = false
    private var latest: (() -> Unit)? = null
    private var shownStatus: String? = null
    private var drawn: List<Any?>? = null
    private var spaces: List<SpaceInfo> = emptyList()

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (model.ui.value.busy) {
                moveTaskToBack(true)
            } else {
                model.show(Mode.Browse)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = ViewModelProvider(this)[SpacesViewModel::class.java]
        // Overrides a portrait lock in the manifest; still follows the user's rotate setting.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        enterFullscreen()
        buildScreen()
        onBackPressedDispatcher.addCallback(this, back)
        val c = model.controller
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.refresh()
                combine(
                    combine(c.spaces, c.state, c.copyState) { s, b, p -> Triple(s, b, p) },
                    combine(model.ui, model.playStats, model.modSettings) { u, t, m ->
                        Triple(u, t, m)
                    }
                ) { left, right ->
                    {
                        render(
                            left.first,
                            left.second,
                            left.third,
                            right.first,
                            right.second,
                            right.third
                        )
                    }
                }.collect { latest = it; it() }
            }
        }
    }

    /** Only called when the manifest handles rotation itself; otherwise onCreate runs again. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if ((newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) == wide) return
        spinner.stop()
        cursor?.stop()
        cursor = null
        shownStatus = null
        drawn = null
        buildScreen()
        latest?.invoke()
        hideSystemBars()
    }

    override fun onStop() {
        spinner.stop()
        cursor?.stop()
        shownStatus = null
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun <T : View> take(source: View, id: Int): T =
        source.findViewById<T>(id).also { (it.parent as ViewGroup).removeView(it) }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun buildScreen() {
        val source = layoutInflater.inflate(R.layout.activity_launcher, null)
        val prompt: TextView = take(source, R.id.prompt)
        val title: TextView = take(source, R.id.title)
        marker = take(source, R.id.marker)
        status = take(source, R.id.status)
        primary = take(source, R.id.action)
        primary.gravity = Gravity.CENTER
        primary.includeFontPadding = false
        primary.setLineSpacing(0f, 1.15f)
        scan = take(source, R.id.scan)
        ink = status.currentTextColor
        spinner = GlyphSpinner(marker)
        for (v in listOf(marker, status)) v.typeface = Fonts.regular(this)
        for (v in listOf(prompt, title, primary)) v.typeface = Fonts.medium(this)

        gear = label("\u2699\uFE0E", 24f, R.color.text_dim).apply {
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            isFocusable = true
            setOnClickListener {
                pageScroll.scrollTo(0, 0)
                when (model.ui.value.mode) {
                    Mode.Settings -> model.show(Mode.Browse)
                    else -> model.show(Mode.Settings)
                }
            }
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(prompt, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(gear, LinearLayout.LayoutParams(-2, -2))
        }
        val top = column()
        top.addView(LinearLayout(this).apply {
            minimumHeight = dp(96)
            setPadding(0, dp(16), 0, dp(12))
            addView(marker, LinearLayout.LayoutParams(dp(28), -2))
            addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        })
        list = column()
        footer = column()
        val scroll = ScrollView(this).apply { addView(list) }
        val bottom = column().apply {
            addView(scan, LinearLayout.LayoutParams(-1, scan.layoutParams.height))
            addView(footer)
        }

        wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        scan.visibility = View.INVISIBLE
        val root = column()
        val body = if (wide) LinearLayout(this) else column()
        root.addView(header)
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        panes = body
        page = column()
        pageScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            visibility = View.GONE
            val width = if (wide) dp(560) else -1
            addView(page, FrameLayout.LayoutParams(width, -2, Gravity.CENTER_HORIZONTAL))
        }
        root.addView(pageScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.background = source.findViewById<View>(R.id.root).background
        if (wide) {
            val left = column().apply {
                addView(top)
                addView(Space(context), LinearLayout.LayoutParams(-1, 0, 1f))
                addView(bottom)
            }
            val leftScroll = ScrollView(this).apply {
                isFillViewport = true
                addView(left)
            }
            body.addView(leftScroll, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(24) })
            body.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))
        } else {
            body.addView(top)
            body.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            body.addView(bottom)
        }
        setContentView(root)
        val p = dp(20)
        root.setPadding(p, p, p, p)
    }

    private fun render(
        state: SpaceListState,
        box: BoxState,
        copy: CopyState,
        ui: Ui,
        stats: PlayStats?,
        mods: ModSettings
    ) {
        (state as? SpaceListState.Ready)?.let { spaces = it.spaces }
        back.isEnabled = ui.busy || ui.mode != Mode.Browse
        val selected = spaces.firstOrNull { it.id == ui.selected } ?: spaces.firstOrNull()
        current = selected?.id ?: DEFAULT_SPACE_ID
        val copying = copy is CopyState.Running
        val failed = state is SpaceListState.Failed

        // Only structure is in the key. Selection and busy are updated in place.
        val key = listOf(
            ui.mode, copying, failed, spaces.map { it.id }, box == BoxState.GameMissing,
            stats.takeIf { ui.mode == Mode.Settings }
        )
        if (key != drawn) {
            val newScreen = drawn?.first() != ui.mode
            drawn = key
            list.removeAllViews()
            footer.removeAllViews()
            binds.clear()
            modBinds.clear()
            log = null
            when {
                copying -> {
                    log = paragraph("")
                    buttons(getString(R.string.spaces_cancel_copy) to { model.cancelCopy() })
                }
                ui.mode == Mode.Settings -> renderSettings(stats)
                failed -> main(getString(R.string.action_retry_id)) { model.refresh() }
                selected != null -> renderMode(box, ui.mode)
            }
            if (newScreen) enter(if (ui.mode == Mode.Settings) page else list)
        }
        if (selected != null) binds.forEach { it(ui, selected) }
        if (ui.mode == Mode.Settings) modBinds.forEach { it(mods) }
        scan.visibility = if (ui.busy) View.VISIBLE else View.INVISIBLE
        val portfolio = ui.mode == Mode.Settings && copy !is CopyState.Running
        panes.visibility = if (portfolio) View.GONE else View.VISIBLE
        pageScroll.visibility = if (portfolio) View.VISIBLE else View.GONE
        gear.text = if (portfolio) "\u2715" else "\u2699\uFE0E"
        gear.contentDescription = getString(
            if (portfolio) R.string.spaces_return else R.string.spaces_settings
        )
        gear.enable(!ui.busy)
        renderStatus(state, box, copy, ui, selected)
    }

    private fun renderMode(box: BoxState, mode: Mode) {
        val cancel = getString(R.string.spaces_back) to { model.show(Mode.Browse) }
        val ids = spaces.map { it.id }
        when {
            mode is Mode.PickTarget && mode.source in ids -> {
                for (s in spaces.filter { it.id != mode.source }) {
                    row(s.id, false) { model.show(Mode.ConfirmCopy(mode.source, s.id)) }
                }
                buttons(cancel)
            }
            mode is Mode.ConfirmCopy && mode.source in ids && mode.target in ids -> {
                val from = name(mode.source)
                val to = name(mode.target)
                paragraph(getString(R.string.spaces_confirm_copy, from, to))
                if (!spaces.first { it.id == mode.source }.gameInstalled) {
                    paragraph(getString(R.string.spaces_maybe_empty, from, to))
                }
                main(getString(R.string.spaces_replace, to)) {
                    model.copy(mode.source, mode.target)
                }
                buttons(cancel)
            }
            mode is Mode.ConfirmDelete && mode.id in ids -> {
                paragraph(getString(R.string.spaces_confirm_delete, name(mode.id)))
                main(getString(R.string.spaces_delete_named, name(mode.id))) {
                    model.delete(mode.id)
                }
                buttons(cancel)
            }
            else -> browse(box)
        }
    }

    private fun browse(box: BoxState) {
        for (s in spaces) row(s.id, true) { model.select(s.id) }
        val add = chip(getString(R.string.spaces_new)) { model.create() }
        list.addView(add, spaced())
        binds += { ui, _ -> add.enable(!ui.busy) }

        if (box == BoxState.GameMissing) {
            main(getString(R.string.box_store), ::openStore)
            val (retry) = buttons(
                getString(R.string.action_retry_id) to { model.play(current) }
            )
            binds += { ui, _ ->
                primary.enable(!ui.busy)
                retry.enable(!ui.busy)
            }
            return
        }
        main("") { model.play(current) }
        val (copy, delete) = buttons(
            getString(R.string.spaces_copy) to { model.show(Mode.PickTarget(current)) },
            getString(R.string.spaces_delete) to { model.show(Mode.ConfirmDelete(current)) }
        )
        binds += { ui, selected ->
            val label = getString(R.string.spaces_play, name(selected.id))
            primary.text = getString(R.string.action_format, label)
            primary.contentDescription = label
            primary.enable(!ui.busy)
            copy.enable(!ui.busy && spaces.size > 1)
            // Always present, so the buttons do not jump between spaces.
            delete.enable(!ui.busy && !selected.isDefault)
        }
    }

    private fun renderStatus(
        state: SpaceListState, box: BoxState, copy: CopyState, ui: Ui, selected: SpaceInfo?
    ) {
        val note = ui.note
        val mode = ui.mode
        when {
            copy is CopyState.Running -> progress(copy)
            state is SpaceListState.Loading && spaces.isEmpty() ->
                message(null, R.color.accent, getString(R.string.spaces_loading))
            state is SpaceListState.Failed ->
                message(Glyph.ERR, R.color.err, getString(R.string.spaces_load_failed))
            ui.busy -> message(
                null, R.color.accent,
                if (box == BoxState.Preparing) {
                    getString(R.string.box_preparing, game.displayName)
                } else {
                    getString(R.string.spaces_working)
                }
            )
            mode is Mode.PickTarget -> message(
                Glyph.WARN, R.color.accent,
                getString(R.string.spaces_pick, name(mode.source))
            )
            mode is Mode.ConfirmCopy || mode is Mode.ConfirmDelete ->
                message(Glyph.WARN, R.color.warn, getString(R.string.spaces_sure))
            note != null -> {
                val (glyph, tint) = when (note.tone) {
                    Tone.OK -> Glyph.OK to R.color.ok
                    Tone.WARN -> Glyph.WARN to R.color.warn
                    Tone.ERR -> Glyph.ERR to R.color.err
                }
                val arg = note.spaceId?.let(::name) ?: game.displayName
                message(glyph, tint, getString(note.text, arg), note.tone == Tone.OK)
            }
            selected != null -> message(
                Glyph.OK, R.color.ok,
                getString(R.string.spaces_ready, name(selected.id)), true
            )
        }
    }

    /** First line is the headline, the rest is dimmed. A null glyph spins. */
    private fun message(glyph: String?, tint: Int, value: String, blink: Boolean = false) {
        val key = "$glyph|$value"
        if (key == shownStatus) return
        shownStatus = key
        spinner.stop()
        cursor?.stop()
        cursor = null
        marker.setTextColor(color(tint))
        if (glyph == null) spinner.start() else marker.text = glyph
        val text = SpannableStringBuilder(value)
        val cut = value.indexOf('\n')
        if (cut >= 0) {
            text.setSpan(
                ForegroundColorSpan(color(R.color.text_dim)),
                cut, value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        if (blink) {
            text.append(' ').append(Glyph.CURSOR)
            val span = BlinkSpan(color(R.color.accent))
            val end = text.length
            text.setSpan(span, value.length + 1, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            cursor = BlinkingCursor(status, span).also { it.start() }
        }
        status.text = text
        status.contentDescription = value
    }

    private fun progress(copy: CopyState.Running) {
        val p = copy.progress
        val percent =
            if (p.totalBytes > 0) (p.copiedBytes * 100 / p.totalBytes).toInt().coerceIn(0, 100)
            else 0
        message(
            null, R.color.accent,
            getString(R.string.spaces_copying, name(copy.sourceId), name(copy.targetId))
        )
        val steps = listOf(
            R.string.spaces_phase_preparing, R.string.spaces_phase_internal,
            R.string.spaces_phase_external
        ).mapIndexed { i, res ->
            val sign = when {
                i < p.phase.ordinal -> Glyph.OK
                i == p.phase.ordinal -> "›"
                else -> "·"
            }
            "$sign ${getString(res)}"
        }.joinToString("\n")
        val filled = percent / 5
        val bar = "█".repeat(filled) + "░".repeat(20 - filled)
        val detail = getString(
            R.string.spaces_bytes,
            Formatter.formatFileSize(this, p.copiedBytes),
            Formatter.formatFileSize(this, p.totalBytes),
            p.copiedFiles, p.totalFiles
        )
        log?.text = "$bar $percent%\n$detail\n\n$steps"
    }

    private fun row(id: Int, selectable: Boolean, onClick: () -> Unit) {
        val view = tappable(onClick).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(64)
        }
        list.addView(view, spaced())
        binds += bind@{ ui, selected ->
            val space = spaces.firstOrNull { it.id == id } ?: return@bind
            val on = selectable && id == selected.id
            val head = (if (on) "❯ " else "  ") + name(id) +
                if (id == ui.active) "  ●" else ""
            val info = getString(
                if (space.gameInstalled) R.string.spaces_installed
                else R.string.spaces_not_installed
            )
            val value = SpannableStringBuilder("$head\n  $info")
            for (span in listOf(
                ForegroundColorSpan(color(R.color.text_dim)), RelativeSizeSpan(0.8f)
            )) {
                value.setSpan(span, head.length, value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            view.text = value
            view.isSelected = on
            style(view, on)
            view.enable(!ui.busy)
        }
    }

    private fun style(view: View, strong: Boolean) {
        if (view.tag == strong) return
        view.tag = strong
        val tint = color(if (strong) R.color.accent else R.color.text_dim)
        view.background = GradientDrawable().apply {
            cornerRadius = dp(4).toFloat()
            setStroke(dp(1), if (strong) tint else (tint and 0x00FFFFFF) or 0x55000000)
            if (strong) setColor((tint and 0x00FFFFFF) or 0x1A000000)
        }
    }

    private fun View.enable(on: Boolean) {
        isEnabled = on
        alpha = if (on) 1f else 0.4f
    }

    private fun tappable(onClick: () -> Unit) = TextView(this).apply {
        typeface = Fonts.regular(this@LauncherActivity)
        textSize = 16f
        setTextColor(ink)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        style(this, false)
        isFocusable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }

    private fun chip(label: String, onClick: () -> Unit) = tappable(onClick).apply {
        text = getString(R.string.action_format, label)
        contentDescription = label
        textSize = 15f
        gravity = Gravity.CENTER
        includeFontPadding = false
        setLineSpacing(0f, 1.15f)
        setSingleLine(false)
        maxLines = 3
        setPadding(dp(10), dp(8), dp(10), dp(8))
        minHeight = dp(48)
    }

    private fun buttonRow() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
    }

    private fun main(label: String, onClick: () -> Unit) {
        primary.text = getString(R.string.action_format, label)
        primary.contentDescription = label
        primary.visibility = View.VISIBLE
        primary.enable(true)
        primary.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
        footer.addView(primary, spaced())
    }

    private fun buttons(vararg items: Pair<String, () -> Unit>): List<TextView> {
        val row = buttonRow()
        val views = items.mapIndexed { i, (label, onClick) ->
            chip(label, onClick).also {
                row.addView(
                    it,
                    LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(8) }
                )
            }
        }
        footer.addView(row, spaced())
        return views
    }

    private fun paragraph(value: String) = TextView(this).apply {
        text = value
        textSize = 15f
        typeface = Fonts.regular(this@LauncherActivity)
        setTextColor(ink)
        setLineSpacing(0f, 1.2f)
    }.also { list.addView(it, spaced()) }

    private fun spaced() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }

    private fun enter(view: View) {
        if (!Motion.enabled(this)) return
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(160).start()
    }

    private fun name(id: Int): String = getString(R.string.spaces_numbered, id)

    /** The developer's portfolio, laid out as a terminal session. */
    private fun renderSettings(stats: PlayStats?) {
        page.removeAllViews()
        val monogram = card(
            label("F", 36f, R.color.accent, true).apply { gravity = Gravity.CENTER },
            highlight = true
        ).apply { gravity = Gravity.CENTER }
        val identity = column().apply {
            addView(label(getString(R.string.pf_name), 28f, medium = true))
            addView(label(getString(R.string.pf_role), 15f, R.color.accent))
            addView(label(getString(R.string.pf_age), 14f, R.color.text_dim))
        }
        val hero = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(monogram, LinearLayout.LayoutParams(dp(84), dp(84)))
            addView(identity, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) })
        }
        page.addView(hero, spaced())

        section("whoami")
        page.addView(label(getString(R.string.pf_about)), spaced())

        section("ls proyek/")
        page.addView(card(
            label(getString(R.string.pf_project), 18f, medium = true),
            label(getString(R.string.pf_project_desc, game.displayName), 14f, R.color.text_dim),
            label(getString(R.string.pf_project_tags), 13f, R.color.accent)
        ), spaced())

        section("cat stack.txt")
        page.addView(label(getString(R.string.pf_stack)), spaced())

        section("uptime --game")
        val total = stats?.let {
            val m = it.totalMillis / 60_000
            getString(R.string.spaces_duration, m / 1440, m / 60 % 24, m % 60)
        } ?: getString(R.string.spaces_no_stats)
        var caption = getString(R.string.pf_wasted)
        if (stats != null) {
            val since = java.text.DateFormat.getDateInstance()
                .format(java.util.Date(stats.sinceEpochMillis))
            caption += "\n" + getString(R.string.spaces_since, since)
        }
        page.addView(card(
            label(total, 22f, R.color.warn, true),
            label(caption, 13f, R.color.text_dim)
        ), spaced())

        section("cat mod_settings.txt")
        modRow(
            ModToggle.FREE_IAP, R.string.mod_free_iap, R.string.mod_free_iap_desc
        )
        modRow(
            ModToggle.INFINITY_PACK, R.string.mod_infinity_pack, R.string.mod_infinity_pack_desc
        )
        modRow(ModToggle.NO_ADS, R.string.mod_no_ads, R.string.mod_no_ads_desc)
        modRow(ModToggle.UNLOCK_SKINS, R.string.mod_unlock_skins, R.string.mod_unlock_skins_desc)
        modRow(
            ModToggle.UNLOCK_ACHIEVEMENTS,
            R.string.mod_unlock_achievements,
            R.string.mod_unlock_achievements_desc
        )
        modRow(
            ModToggle.HOLD_SPELL_BUY,
            R.string.mod_hold_spell_buy,
            R.string.mod_hold_spell_buy_desc
        )
        modRow(
            ModToggle.CONTROL_ALL_UNITS,
            R.string.mod_control_all_units,
            R.string.mod_control_all_units_desc
        )
        modModeRow()

        section("contact")
        val telegram = card(
            label("Telegram", 18f, medium = true),
            label("t.me/aeeL2  \u2197", 15f, R.color.accent),
            highlight = true
        ).apply {
            isFocusable = true
            contentDescription = getString(R.string.spaces_telegram)
            setOnClickListener { open("https://t.me/aeeL2") }
        }
        page.addView(telegram, spaced())

        val end = label("\u2014 EOF \u2014", 12f, R.color.text_dim).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, dp(8))
        }
        page.addView(end, spaced())

        if (!Motion.enabled(this)) return
        for (i in 0 until page.childCount) {
            page.getChildAt(i).apply {
                alpha = 0f
                translationY = dp(8).toFloat()
                animate().alpha(1f).translationY(0f)
                    .setStartDelay(i * 35L).setDuration(180).start()
            }
        }
    }

    private fun label(
        value: CharSequence, size: Float = 15f, tint: Int? = null, medium: Boolean = false
    ) = TextView(this).apply {
        text = value
        textSize = size
        typeface =
            if (medium) Fonts.medium(this@LauncherActivity)
            else Fonts.regular(this@LauncherActivity)
        setTextColor(tint?.let { color(it) } ?: ink)
        setLineSpacing(0f, 1.25f)
    }

    private fun modRow(toggle: ModToggle, titleRes: Int, descRes: Int) {
        val title = label(getString(titleRes), 16f, medium = true)
        val state = label("", 13f, R.color.accent, true)
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(state)
        }
        val row = card(head, label(getString(descRes), 13f, R.color.text_dim)).apply {
            isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                model.toggleMod(toggle)
            }
        }
        page.addView(row, spaced())
        modBinds += bind@{ settings ->
            val on = settings[toggle]
            state.text = getString(if (on) R.string.mod_on else R.string.mod_off)
            state.setTextColor(color(if (on) R.color.ok else R.color.text_dim))
            row.contentDescription = getString(
                R.string.mod_toggle_description, getString(titleRes), state.text
            )
        }
    }

    private fun modModeRow() {
        val number = ModNumber.CONTROL_ALL_MODE
        val title = label(getString(R.string.mod_control_all_mode), 16f, medium = true)
        val state = label("", 13f, R.color.accent, true)
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(state)
        }
        val row = card(
            head,
            label(getString(R.string.mod_control_all_mode_desc), 13f, R.color.text_dim)
        ).apply {
            isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                model.cycleMod(number)
            }
        }
        page.addView(row, spaced())
        modBinds += bind@{ settings ->
            val modeB = settings[number] == 1
            state.text = getString(if (modeB) R.string.mod_mode_b else R.string.mod_mode_a)
            state.setTextColor(color(if (modeB) R.color.warn else R.color.accent))
            row.contentDescription = getString(
                R.string.mod_toggle_description, getString(R.string.mod_control_all_mode),
                state.text
            )
        }
    }

    private fun section(command: String) {
        val value = SpannableStringBuilder("$ $command")
        value.setSpan(
            ForegroundColorSpan(color(R.color.accent)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        page.addView(
            label(value, 13f, R.color.text_dim),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(28) }
        )
    }

    private fun card(vararg rows: View, highlight: Boolean = false): LinearLayout {
        val tint = color(if (highlight) R.color.accent else R.color.text_dim) and 0x00FFFFFF
        val box = GradientDrawable()
        box.cornerRadius = dp(6).toFloat()
        box.setColor(tint or 0x14000000)
        box.setStroke(dp(1), tint or (if (highlight) 0x99000000.toInt() else 0x40000000))
        return column().apply {
            background = box
            setPadding(dp(16), dp(12), dp(16), dp(12))
            rows.forEach { addView(it) }
        }
    }


    private fun openStore() {
        val id = game.packageName
        open("market://details?id=$id", "https://play.google.com/store/apps/details?id=$id")
    }

    /** Opens the first address that some installed app can handle. */
    private fun open(vararg urls: String) {
        for (url in urls) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                return
            } catch (t: Throwable) {
                Log.e("Launcher", "Cannot open $url: $t")
            }
        }
    }

    private fun color(res: Int): Int = ContextCompat.getColor(this, res)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun enterFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
        }
        hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
