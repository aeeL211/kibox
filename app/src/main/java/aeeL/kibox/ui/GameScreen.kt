package aeeL.kibox.ui

import aeeL.kibox.R
import android.widget.LinearLayout
import java.text.DateFormat
import java.util.Date

/** One game: its spaces, play time and mod. The primary action sits in the shell. */
class GameScreen(private val host: ScreenHost, private val gameId: String) : Screen {
    private val context = host.context
    private val info = context.caption()
    private val empty = context.label(context.getString(R.string.spaces_empty), tint = R.color.text_dim)
    private val spaces = KeyedColumn(context)
    private val add = context.button(context.getString(R.string.space_add)) {
        host.ifIdle { createSpace() }
    }
    private val copy = context.button(context.getString(R.string.space_copy)) { pickCopySource() }
    private val delete = context.button(context.getString(R.string.space_delete), danger = true) {
        confirmDelete()
    }
    private val recheck = context.button(context.getString(R.string.retry)) { host.actions.refresh() }
    private val playTime = context.label(tint = R.color.warn, medium = true)
    private val playCaption = context.caption()
    private val mod = ModPanel(host)

    private val content = context.column(
        info, context.section(R.string.section_spaces), empty, spaces, add,
        LinearLayout(context).apply {
            isBaselineAligned = false
            addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            addView(delete, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(8) })
        },
        recheck,
        context.section(R.string.section_uptime), playTime, playCaption,
        context.section(R.string.section_mod), mod.view
    )
    override val view = context.scrolling(content)

    override fun bind(state: KiboxUiState): Chrome {
        val page = state.game?.takeIf { it.game.id == gameId }
        view.visibility = if (page == null) android.view.View.INVISIBLE else android.view.View.VISIBLE
        if (page == null) {
            val name = state.games.firstOrNull { it.id == gameId }?.displayName ?: gameId
            return Chrome(name, "", context.getString(R.string.loading), loading = true)
        }

        val game = page.game
        val selected = page.spaces.firstOrNull { it.id == page.selectedSpaceId }
            ?: page.spaces.firstOrNull()
        val idle = !state.busy
        // A space that already holds a clone can still run without the device install.
        val needsStore = !game.deviceInstalled && selected?.cloneInstalled != true

        info.text = context.lines(
            game.packageName to null,
            context.getString(
                if (game.deviceInstalled) R.string.device_installed else R.string.device_missing
            ) to if (game.deviceInstalled) null else R.color.warn
        )

        empty.show(page.spaces.isEmpty())
        spaces.submit(page.spaces, { it.id }, { ListRow(context) }) { row, space ->
            bindSpace(row, space, space.id == selected?.id, idle, game.modInstalled)
        }
        add.enable(idle)
        copy.enable(idle && page.spaces.size > 1)
        delete.enable(idle && selected != null && !selected.isDefault)
        recheck.show(needsStore)
        recheck.enable(idle)

        bindPlayTime(page.playStats, selected)
        mod.bind(page, selected, state.busy)

        val running = selected?.running == true
        return Chrome(
            title = game.displayName,
            tag = if (game.mod is PackageState.Failed) context.getString(R.string.mod_failed_short)
            else context.modStatus(game).first,
            idle = when {
                needsStore -> context.getString(R.string.game_missing, game.displayName)
                selected == null -> context.getString(R.string.spaces_empty)
                running -> context.getString(R.string.game_running, selected.name)
                else -> context.getString(R.string.game_ready, selected.name)
            },
            idleTone = if (needsStore || selected == null) Tone.WARN else Tone.OK,
            action = when {
                needsStore -> PrimaryAction(context.getString(R.string.open_store), idle) {
                    host.openStore(game.packageName)
                }
                selected != null -> PrimaryAction(
                    context.getString(R.string.play, selected.name), idle
                ) { host.ifIdle { play(selected.id) } }
                else -> null
            }
        )
    }

    private fun bindSpace(
        row: ListRow, space: SpaceCard, selected: Boolean, enabled: Boolean, modInstalled: Boolean
    ) {
        val head = buildString {
            append(if (selected) "❯ " else "  ").append(space.name)
            if (space.isDefault) {
                append("  ").append(
                    context.getString(R.string.tag_format, context.getString(R.string.space_default))
                )
            }
        }
        val clone = context.getString(
            when {
                !space.cloneInstalled -> R.string.clone_missing
                space.cloneNeedsUpdate -> R.string.clone_update
                else -> R.string.clone_installed
            }
        ) to if (space.cloneNeedsUpdate) R.color.warn else null
        val extra = mutableListOf<Pair<String, Int?>>(clone)
        if (space.running) {
            extra += "${Glyph.OK} ${context.getString(R.string.space_running)}" to R.color.ok
        }
        if (modInstalled) {
            extra += context.getString(
                if (space.modEnabled) R.string.space_mod_on else R.string.space_mod_off
            ) to if (space.modEnabled) R.color.accent else null
        }
        row.bind(head, context.lines(*extra.toTypedArray()), selected, enabled) {
            host.ifIdle { selectSpace(space.id) }
        }
    }

    private fun bindPlayTime(stats: PlayStats?, selected: SpaceCard?) {
        val minutes = stats?.let { it.totalMillis / 60_000 }
        playTime.text = minutes?.let {
            context.getString(R.string.play_duration, it / 1440, it / 60 % 24, it % 60)
        } ?: context.getString(R.string.play_unknown)
        var caption = selected?.let { context.getString(R.string.play_caption, it.name) }.orEmpty()
        if (stats != null) {
            val since = DateFormat.getDateInstance().format(Date(stats.sinceEpochMillis))
            caption += "\n" + context.getString(R.string.play_since, since)
        }
        playCaption.text = caption
    }

    private fun page() = host.state().game?.takeIf { it.game.id == gameId }

    private fun confirmDelete() {
        val page = page() ?: return
        val space = page.spaces.firstOrNull { it.id == page.selectedSpaceId } ?: return
        if (space.isDefault) return
        host.dialogs.confirm(
            context.getString(R.string.delete_title, space.name),
            context.getString(R.string.delete_message, space.name),
            context.getString(R.string.delete_confirm)
        ) {
            if (page()?.spaces?.any { it.id == space.id } == true) {
                host.ifIdle { deleteSpace(space.id) }
            }
        }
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
            context.getString(R.string.copy_confirm)
        ) {
            val ids = page()?.spaces?.map { it.id }.orEmpty()
            if (source.id in ids && target.id in ids) {
                host.ifIdle { copySpaceData(source.id, target.id) }
            }
        }
    }
}
