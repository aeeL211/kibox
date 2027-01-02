package aeeL.kibox.ui

import aeeL.kibox.R
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import java.text.DateFormat
import java.util.Date

/** One game: art, its spaces, play time and mod. The primary action sits in the shell. */
class GameScreen(private val host: ScreenHost, private val gameId: String) : Screen {
    private val context = host.context
    private var artFor: Boolean? = null

    private val banner = BannerView(context).apply { topScrim = !host.landscape }
    private val icon = context.iconView()
    private val name = context.label(style = R.style.Term_Text_Title, medium = true).apply {
        gravity = Gravity.CENTER
    }
    private val summary = context.label(medium = true).apply { gravity = Gravity.CENTER }
    private val heroView = FrameLayout(context).apply {
        val height = if (host.landscape) 180 else 240
        addView(banner, FrameLayout.LayoutParams(-1, context.dp(height)))
        val stack = context.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(icon, LinearLayout.LayoutParams(context.dp(104), context.dp(104)))
            addView(name, context.spaced(12))
            addView(summary, context.spaced(4))
        }
        addView(stack, FrameLayout.LayoutParams(-1, -2).apply {
            topMargin = if (host.landscape) context.dp(24) else context.dp(108)
        })
    }

    private val empty = context.label(context.getString(R.string.spaces_empty), tint = R.color.text_dim)
    private val chips = KeyedColumn(context).apply {
        orientation = LinearLayout.HORIZONTAL
        itemParams = { LinearLayout.LayoutParams(-2, -2).apply { marginEnd = context.dp(8) } }
    }
    private val add = context.square("+", context.getString(R.string.space_add)) {
        host.ifIdle(context.getString(R.string.loader_create)) { createSpace() }
    }
    private val more = context.square("⋯", context.getString(R.string.space_more)) { showSpaceMenu() }
    private val detail = context.caption()
    private val recheck = context.button(context.getString(R.string.retry)) { host.actions.refresh() }
    private val mod = ModPanel(host)

    private val spaceRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        val scroller = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }
        addView(scroller, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(8) })
        addView(add)
        addView(more, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
    }
    private val body = context.column(
        context.section(R.string.section_spaces), empty, spaceRow, detail, recheck, mod.view
    )
    private val scroll = context.scrolling(
        context.column().apply {
            if (!host.landscape) addView(heroView, LinearLayout.LayoutParams(-1, -2))
            val side = if (host.landscape) 0 else context.dp(16)
            body.setPadding(side, 0, side, context.dp(16))
            addView(body, LinearLayout.LayoutParams(-1, -2))
        }
    )

    private val barIcon = context.iconView()
    private val barTitle = context.label(style = R.style.Term_Text_Title, medium = true)
    private val back = ImageButton(context).apply {
        setImageResource(R.drawable.ic_back)
        setBackgroundResource(R.drawable.bg_item)
        contentDescription = context.getString(R.string.back)
        onTap { host.actions.back() }
    }
    private val bar = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(barIcon, LinearLayout.LayoutParams(context.dp(52), context.dp(48)))
        addView(barTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(12) })
        addView(back, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
    }

    override val view: View = if (host.landscape) scroll else FrameLayout(context).apply {
        addView(scroll, FrameLayout.LayoutParams(-1, -1))
        addView(bar, FrameLayout.LayoutParams(-1, -2))
    }

    override val hero: View? = if (host.landscape) heroView else null

    init {
        collapse(false)
        if (!host.landscape) {
            scroll.setOnScrollChangeListener { _, _, y, _, _ ->
                collapse(y > heroView.height - bar.height)
            }
        }
    }

    /** At the top only the back arrow floats on the art; scrolled, the bar turns solid. */
    private fun collapse(on: Boolean) {
        bar.setBackgroundColor(if (on) context.color(R.color.background) else 0)
        barIcon.visibility = if (on) View.VISIBLE else View.INVISIBLE
        barTitle.visibility = barIcon.visibility
    }

    override fun bind(state: KiboxUiState): Chrome {
        bar.setPadding(context.dp(16), host.insetTop + context.dp(8), context.dp(8), context.dp(8))
        val page = state.game?.takeIf { it.game.id == gameId }
        scroll.visibility = if (page == null) View.INVISIBLE else View.VISIBLE
        heroView.visibility = scroll.visibility
        if (page == null) {
            val title = state.games.firstOrNull { it.id == gameId }?.displayName ?: gameId
            return Chrome(title, context.getString(R.string.loading), loading = true)
        }

        val game = page.game
        val selected = page.spaces.firstOrNull { it.id == page.selectedSpaceId }
            ?: page.spaces.firstOrNull()
        val idle = !state.busy
        // A space that already holds a clone can still run without the device install.
        val needsStore = !game.deviceInstalled && selected?.cloneInstalled != true
        val running = selected?.running == true

        if (artFor != game.deviceInstalled) {
            artFor = game.deviceInstalled
            banner.bind(game, host.icon(game))
            icon.setImageDrawable(host.icon(game))
            barIcon.setImageDrawable(host.icon(game))
        }
        name.text = game.displayName
        barTitle.text = game.displayName
        summary.text = when {
            needsStore -> "${Glyph.WARN} ${context.getString(R.string.device_missing)}"
            selected == null -> "${Glyph.WARN} ${context.getString(R.string.status_no_space)}"
            running -> "${Glyph.OK} ${context.getString(R.string.status_running, selected.name)}"
            else -> "${Glyph.OK} ${context.getString(R.string.status_ready)}"
        }
        summary.setTextColor(
            context.color(if (needsStore || selected == null) R.color.warn else R.color.ok)
        )

        empty.show(page.spaces.isEmpty())
        chips.submit(page.spaces, { it.id }, { SpaceChip(host) }) { chip, space ->
            chip.bind(space, space.id == selected?.id, idle, game.modInstalled)
        }
        add.enable(idle)
        more.enable(idle && selected != null)
        bindDetail(page.playStats, selected, game.modInstalled)
        recheck.show(needsStore)
        recheck.enable(idle)
        mod.bind(page, selected, state.busy)

        val failed = game.mod is PackageState.Failed
        return Chrome(
            title = game.displayName,
            idle = when {
                needsStore -> context.getString(R.string.game_missing, game.displayName)
                failed -> context.getString(R.string.page_mod_failed)
                selected == null -> context.getString(R.string.spaces_empty)
                else -> context.getString(R.string.game_ready, selected.name)
            },
            idleTone = when {
                failed -> Tone.ERR
                needsStore || selected == null -> Tone.WARN
                else -> Tone.OK
            },
            action = when {
                needsStore -> PrimaryAction(
                    context.getString(R.string.open_store), idle, solid = true
                ) { host.openStore(game.packageName) }
                selected != null -> PrimaryAction(
                    context.getString(R.string.play, selected.name), idle, solid = true
                ) {
                    host.ifIdle(context.getString(R.string.loader_play, selected.name)) {
                        play(selected.id)
                    }
                }
                else -> null
            }
        )
    }

    private fun bindDetail(stats: PlayStats?, selected: SpaceCard?, modInstalled: Boolean) {
        detail.show(selected != null)
        if (selected == null) return
        val lines = mutableListOf<Pair<String, Int?>>()
        val clone = context.getString(
            when {
                !selected.cloneInstalled -> R.string.clone_missing
                selected.cloneNeedsUpdate -> R.string.clone_update
                else -> R.string.clone_installed
            }
        )
        val modText = if (!modInstalled) "" else " · " + context.getString(
            if (selected.modEnabled) R.string.space_mod_on else R.string.space_mod_off
        )
        lines += "${selected.name}: $clone$modText" to
            if (selected.cloneNeedsUpdate) R.color.warn else null

        val time = stats?.let {
            val (days, hours, minutes) = playParts(it.totalMillis)
            listOfNotNull(
                if (days > 0) context.getString(R.string.time_days, days.toInt()) else null,
                if (hours > 0) context.getString(R.string.time_hours, hours.toInt()) else null,
                if (minutes > 0 || days + hours == 0L)
                    context.getString(R.string.time_minutes, minutes.toInt()) else null
            ).joinToString(" ")
        } ?: context.getString(R.string.play_unknown)
        lines += context.getString(R.string.play_total, time) to R.color.text
        if (stats != null) {
            val since = DateFormat.getDateInstance().format(Date(stats.sinceEpochMillis))
            lines += context.getString(R.string.play_since, since) to null
        }
        detail.text = context.lines(*lines.toTypedArray())
    }

    private fun page() = host.state().game?.takeIf { it.game.id == gameId }

    private fun selectedSpace() = page()?.let { page ->
        page.spaces.firstOrNull { it.id == page.selectedSpaceId } ?: page.spaces.firstOrNull()
    }

    private fun showSpaceMenu() {
        val spaces = page()?.spaces ?: return
        val space = selectedSpace() ?: return
        val canCopy = spaces.size > 1
        host.dialogs.choose(
            space.name, null, listOf(
                Choice(
                    context.getString(R.string.space_copy),
                    if (canCopy) null else context.getString(R.string.copy_needs_two),
                    enabled = canCopy
                ) { pickCopySource() },
                Choice(context.getString(R.string.space_export)) {
                    host.pickExportZip(gameId, space.id)
                },
                Choice(context.getString(R.string.space_import)) { confirmImport(space) },
                Choice(
                    context.getString(R.string.space_delete),
                    if (space.isDefault) context.getString(R.string.delete_default) else null,
                    enabled = !space.isDefault, danger = true
                ) { confirmDelete() }
            )
        )
    }

    private fun confirmDelete() {
        val space = selectedSpace() ?: return
        if (space.isDefault) return
        host.dialogs.confirm(
            context.getString(R.string.delete_title, space.name),
            context.getString(R.string.delete_message, space.name),
            context.getString(R.string.delete_confirm),
            danger = true
        ) {
            if (page()?.spaces?.any { it.id == space.id } == true) {
                host.ifIdle(context.getString(R.string.loader_delete)) { deleteSpace(space.id) }
            }
        }
    }

    private fun confirmImport(space: SpaceCard) {
        host.dialogs.confirm(
            context.getString(R.string.import_title, space.name),
            context.getString(R.string.import_message, space.name),
            context.getString(R.string.import_confirm),
            danger = true
        ) { host.pickImportZip(gameId, space.id) }
    }

    private fun pickCopySource() {
        val all = page()?.spaces ?: return
        host.dialogs.pick(context.getString(R.string.copy_source_title), all, { it.name }) { source ->
            host.dialogs.pick(
                context.getString(R.string.copy_target_title, source.name),
                all.filter { it.id != source.id }, { it.name }
            ) { target -> confirmCopy(source, target) }
        }
    }

    private fun confirmCopy(source: SpaceCard, target: SpaceCard) {
        var message = context.getString(R.string.copy_message, source.name, target.name)
        if (!source.cloneInstalled) {
            message += "\n\n" +
                context.getString(R.string.copy_maybe_empty, source.name, target.name)
        }
        host.dialogs.confirm(
            context.getString(R.string.copy_title, target.name), message,
            context.getString(R.string.copy_confirm), danger = true
        ) {
            val ids = page()?.spaces?.map { it.id }.orEmpty()
            if (source.id in ids && target.id in ids) {
                host.ifIdle(context.getString(R.string.loader_copy)) {
                    copySpaceData(source.id, target.id)
                }
            }
        }
    }
}

private class SpaceChip(private val host: ScreenHost) : Holder {
    private val context = host.context
    override val view = context.button("") {}.apply {
        setBackgroundResource(R.drawable.bg_row)
        minHeight = context.dp(48)
        minimumHeight = context.dp(48)
    }

    fun bind(space: SpaceCard, selected: Boolean, enabled: Boolean, modInstalled: Boolean) {
        val mark = if (selected) "❯ " else ""
        val live = if (space.running) " ${Glyph.OK}" else ""
        view.text = mark + space.name + live
        view.contentDescription = listOfNotNull(
            context.getString(R.string.space_chip_description, space.name),
            if (space.isDefault) context.getString(R.string.space_default) else null,
            if (space.running) context.getString(R.string.space_running) else null,
            if (!modInstalled) null else context.getString(
                if (space.modEnabled) R.string.space_mod_on else R.string.space_mod_off
            )
        ).joinToString(", ")
        view.isSelected = selected
        view.setTextColor(context.color(if (selected) R.color.accent else R.color.text))
        view.onTap { host.ifIdle { selectSpace(space.id) } }
        view.enable(enabled)
    }
}
