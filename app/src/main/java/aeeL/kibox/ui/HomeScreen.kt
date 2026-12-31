package aeeL.kibox.ui

import aeeL.kibox.R
import android.graphics.drawable.Drawable

/** The hub: every game, and the way into Komponen. */
class HomeScreen(private val host: ScreenHost) : Screen {
    private val context = host.context
    private val empty = context.label(context.getString(R.string.home_empty), tint = R.color.text_dim)
    private val reload = context.button(context.getString(R.string.reload)) { host.actions.refresh() }
    private val games = KeyedColumn(context)
    private val defaultIcon = context.getDrawable(android.R.drawable.sym_def_app_icon)
    private val icons = HashMap<String, Drawable>()

    override val view = context.scrolling(
        context.column(
            context.section(R.string.section_games), empty, reload, games
        )
    )

    override fun bind(state: KiboxUiState): Chrome {
        empty.show(state.games.isEmpty())
        reload.show(state.games.isEmpty())
        reload.enable(!state.busy)
        games.submit(state.games, { it.id }, { ListRow(context, withIcon = true) }) { row, game ->
            val device =
                if (game.deviceInstalled) R.string.device_installed else R.string.device_missing
            row.bindIcon(iconFor(game))
            row.bind(
                game.displayName,
                context.lines(
                    game.packageName to null,
                    context.getString(device) to
                        if (game.deviceInstalled) null else R.color.warn,
                    context.modStatus(game)
                )
            ) { host.actions.openGame(game.id) }
        }

        val updates = state.games.count { it.updateAvailable } +
            state.components.count { it.updateAvailable }
        return Chrome(
            title = context.getString(R.string.title_home),
            tag = if (updates > 0) context.getString(R.string.tag_updates, updates)
            else context.getString(R.string.tag_home),
            idle = if (state.games.isEmpty()) context.getString(R.string.home_empty_status)
            else context.getString(R.string.home_ready, state.games.size),
            idleTone = if (state.games.isEmpty()) Tone.WARN else Tone.OK,
            // Pinned in the shell, so the entry never scrolls away.
            action = PrimaryAction(
                context.getString(
                    if (state.components.any { it.updateAvailable })
                        R.string.components_entry_update
                    else R.string.components_entry
                ),
                enabled = true
            ) { host.actions.openComponents() }
        )
    }

    private fun iconFor(game: GameCard): Drawable? {
        if (!game.deviceInstalled) {
            return defaultIcon
        }
        return icons[game.packageName] ?: try {
            context.packageManager.getApplicationIcon(game.packageName).also {
                icons[game.packageName] = it
            }
        } catch (t: Throwable) {
            defaultIcon
        }
    }
}
