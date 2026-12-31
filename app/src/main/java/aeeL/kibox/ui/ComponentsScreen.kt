package aeeL.kibox.ui

import aeeL.kibox.R
import android.content.Context
import android.widget.LinearLayout

/** Optional downloads such as microG, and which spaces have them. */
class ComponentsScreen(private val host: ScreenHost) : Screen {
    private val context = host.context
    private val empty =
        context.label(context.getString(R.string.components_empty), tint = R.color.text_dim)
    private val reload = context.button(context.getString(R.string.reload)) { host.actions.refresh() }
    private val cards = KeyedColumn(context)
    override val view = context.scrolling(context.column(empty, reload, cards))

    override fun bind(state: KiboxUiState): Chrome {
        empty.show(state.components.isEmpty())
        reload.show(state.components.isEmpty())
        reload.enable(!state.busy)
        cards.submit(state.components, { it.id }, { ComponentView(host, it.id) }) { card, item ->
            card.bind(item, state.busy)
        }
        return Chrome(
            title = context.getString(R.string.title_components),
            tag = context.getString(R.string.tag_components),
            idle = context.getString(R.string.components_ready, state.components.size)
        )
    }
}

private class ComponentView(private val host: ScreenHost, private val id: String) : Holder {
    private val context = host.context
    private val name = context.label(style = R.style.Term_Text_Title, medium = true)
    private val badge = context.label(
        context.getString(R.string.component_update_badge), tint = R.color.warn, medium = true
    )
    private val description = context.label()
    private val versions = context.caption()
    private val progress = PackageProgress(context)
    private var updating = false
    private val fetch = context.button("") { fetchPackage() }
    private val upToDate =
        context.label(context.getString(R.string.component_up_to_date), tint = R.color.ok)
    private val notes = context.column()
    private val cacheNote = context.caption(context.getString(R.string.component_cache_note))
    private val hint =
        context.label(context.getString(R.string.component_download_first), tint = R.color.text_dim)
    private val noSpaces =
        context.label(context.getString(R.string.component_no_spaces), tint = R.color.text_dim)
    private val spaces = KeyedColumn(context)

    override val view = context.column(
        name, badge, description, versions, progress.view, fetch, upToDate, notes, cacheNote,
        context.section(R.string.section_per_space), hint, noSpaces, spaces
    )

    private fun fetchPackage() {
        host.ifIdle { if (updating) updateComponent(id) else downloadComponent(id) }
    }

    fun bind(card: ComponentCard, busy: Boolean) {
        val state = card.state
        val downloaded = state !is PackageState.NotInstalled &&
            (state is PackageState.Idle || card.versionName != null)
        updating = downloaded

        name.text = card.name
        badge.show(card.updateAvailable)
        description.text = card.description
        val current = card.versionName
            ?.takeIf { downloaded }
            ?.let { context.getString(R.string.component_version, it) }
            ?: context.getString(
                if (downloaded) R.string.component_downloaded else R.string.component_not_downloaded
            )
        val latest = card.latestVersionName
            ?.let { "\n" + context.getString(R.string.component_latest, it) }.orEmpty()
        versions.text = current + latest

        progress.bind(state, busy) { fetchPackage() }
        fetch.show(
            state is PackageState.NotInstalled ||
                state is PackageState.Idle && card.updateAvailable
        )
        fetch.relabel(
            context.getString(if (downloaded) R.string.update else R.string.component_download)
        )
        fetch.enable(!busy)
        upToDate.show(state is PackageState.Idle && !card.updateAvailable)

        if (notes.tag != card.notes) {
            notes.tag = card.notes
            notes.removeAllViews()
            for (note in card.notes) {
                val block = context.label(
                    context.getString(R.string.note_format, note), tint = R.color.warn
                ).apply {
                    setBackgroundResource(R.drawable.bg_panel)
                    val p = context.dp(12)
                    setPadding(p, p, p, p)
                }
                notes.addView(block, context.spaced())
            }
        }

        hint.show(!downloaded && card.spaces.isNotEmpty())
        noSpaces.show(card.spaces.isEmpty())
        val ready = !busy && !state.working
        spaces.submit(card.spaces, { it.spaceId }, { SpaceInstallRow(context) }) { row, space ->
            row.bind(card.name, space, ready && (space.installed || downloaded)) {
                if (space.installed) confirmUninstall(card.name, space)
                else host.ifIdle { installComponent(id, space.spaceId) }
            }
        }
    }

    private fun confirmUninstall(component: String, space: ComponentSpace) {
        host.dialogs.confirm(
            context.getString(R.string.uninstall_title, component),
            context.getString(R.string.uninstall_message, component, space.spaceName),
            context.getString(R.string.uninstall)
        ) { host.ifIdle { uninstallComponent(id, space.spaceId) } }
    }
}

private class SpaceInstallRow(private val context: Context) : Holder {
    private val name = context.label(medium = true)
    private val status = context.caption()
    private var onClick: () -> Unit = {}
    private val action = context.button("") { onClick() }
    override val view = LinearLayout(context).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundResource(R.drawable.bg_panel)
        val p = context.dp(12)
        setPadding(p, p, p, p)
        addView(context.column(name, status), LinearLayout.LayoutParams(0, -2, 1f))
        addView(action, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
    }

    fun bind(component: String, space: ComponentSpace, enabled: Boolean, click: () -> Unit) {
        onClick = click
        name.text = space.spaceName
        status.text = when {
            !space.installed -> context.getString(R.string.component_space_missing)
            space.installedVersionName != null ->
                context.getString(R.string.component_space_version, space.installedVersionName)
            else -> context.getString(R.string.component_space_installed)
        }
        status.setTextColor(context.color(if (space.installed) R.color.ok else R.color.text_dim))
        action.relabel(context.getString(if (space.installed) R.string.uninstall else R.string.install))
        action.contentDescription = context.getString(
            if (space.installed) R.string.uninstall_description else R.string.install_description,
            component, space.spaceName
        )
        action.enable(enabled)
    }
}
