package aeeL.kibox.ui

import aeeL.kibox.R
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout

/** The hub: every game, and the way into Komponen. */
class HomeScreen(private val host: ScreenHost) : Screen {
    private val context = host.context
    private val empty = context.label(context.getString(R.string.home_empty), tint = R.color.text_dim)
    private val reload = context.button(context.getString(R.string.reload)) { host.actions.refresh() }
    private val games = KeyedColumn(context).apply { itemParams = { context.spaced(12) } }

    override val view = context.scrolling(
        context.column(context.section(R.string.section_games), empty, reload, games)
    )

    override fun bind(state: KiboxUiState): Chrome {
        empty.show(state.games.isEmpty())
        reload.show(state.games.isEmpty())
        reload.enable(!state.busy)
        games.submit(state.games, { it.id }, { GameCardView(host) }) { card, game -> card.bind(game) }

        val failed = state.games.firstOrNull { it.mod is PackageState.Failed }
        return Chrome(
            title = context.getString(R.string.title_home),
            idle = when {
                state.games.isEmpty() -> context.getString(R.string.home_empty_status)
                failed != null -> context.getString(R.string.home_mod_failed, failed.displayName)
                else -> context.getString(R.string.home_ready, state.games.size)
            },
            idleTone = when {
                failed != null -> Tone.ERR
                state.games.isEmpty() -> Tone.WARN
                else -> Tone.OK
            },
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
}

/** Art on top, the icon overlapping its lower edge, name and mod status beside it. */
private class GameCardView(private val host: ScreenHost) : Holder {
    private val context = host.context
    private val banner = BannerView(context).apply { fadeTo = context.color(R.color.surface) }
    private val path = context.label(tint = R.color.text)
    private val icon = context.iconView()
    private val name = context.label(style = R.style.Term_Text_Title, medium = true)
    private val status = context.caption()
    private var artFor: Boolean? = null

    override val view = FrameLayout(context).apply {
        setBackgroundResource(R.drawable.bg_panel)
        clipToOutline = true
        foreground = context.getDrawable(R.drawable.fg_card)
        isFocusable = true
        val pad = context.dp(12)
        addView(banner, FrameLayout.LayoutParams(-1, context.dp(96)))
        path.setPadding(pad, pad, pad, 0)
        path.setShadowLayer(4f, 0f, 1f, context.color(R.color.background))
        addView(path)
        val row = LinearLayout(context).apply {
            setPadding(pad, 0, pad, pad)
            addView(icon, LinearLayout.LayoutParams(context.dp(64), context.dp(64)))
            val words = context.column(name, status).apply { setPadding(0, context.dp(36), 0, 0) }
            addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = pad })
            val arrow = context.label("›", R.style.Term_Text_Title, R.color.accent)
            addView(arrow, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.BOTTOM
                marginStart = context.dp(8)
                bottomMargin = context.dp(8)
            })
        }
        addView(row, FrameLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(60) })
    }

    fun bind(game: GameCard) {
        if (artFor != game.deviceInstalled) {
            artFor = game.deviceInstalled
            banner.bind(game, host.icon(game))
            icon.setImageDrawable(host.icon(game))
        }
        path.text = context.getString(R.string.path_format, game.id)
        name.text = game.displayName

        val (text, tint) = context.modStatus(game)
        val glyph = when (tint) {
            R.color.ok -> "${Glyph.OK} "
            R.color.warn -> "${Glyph.WARN} "
            R.color.err -> "${Glyph.ERR} "
            else -> ""
        }
        val mod = glyph + text to tint
        status.text = if (game.deviceInstalled) context.lines(mod) else context.lines(
            "${Glyph.WARN} ${context.getString(R.string.device_missing)}" to R.color.warn, mod
        )
        view.contentDescription = "${game.displayName}, ${status.text}"
        view.onTap { host.actions.openGame(game.id) }
    }
}
