package aeeL.kibox.ui

import aeeL.kibox.R
import android.content.Context
import android.view.View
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
        val failed = state.components.any { it.state is PackageState.Failed }
        return Chrome(
            title = context.getString(R.string.title_components),
            idle = if (failed) context.getString(R.string.component_failed)
            else context.getString(R.string.components_ready, state.components.size),
            idleTone = if (failed) Tone.ERR else Tone.OK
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
    private val authHint =
        context.label(context.getString(R.string.component_login_hint), tint = R.color.text_dim)
    private val noSpaces =
        context.label(context.getString(R.string.component_no_spaces), tint = R.color.text_dim)
    private val spaces = KeyedColumn(context)

    override val view = context.column(
        name, badge, description, versions, progress.view, fetch, upToDate,
        context.section(R.string.section_per_space), hint, authHint, noSpaces, spaces, notes,
        cacheNote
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
        authHint.show(card.authSupported && card.spaces.isNotEmpty())
        noSpaces.show(card.spaces.isEmpty())
        val ready = !busy && !state.working
        spaces.submit(card.spaces, { it.spaceId }, { SpaceInstallRow(context) }) { row, space ->
            row.bind(
                component = card.name,
                space = space,
                authSupported = card.authSupported,
                downloaded = downloaded,
                ready = ready,
                onLogin = { host.ifIdle { loginComponent(id, space.spaceId) } },
                onAccounts = { host.ifIdle { openComponentAccounts(id, space.spaceId) } },
                onAction = {
                    if (space.installed) confirmUninstall(card.name, space)
                    else host.ifIdle { installComponent(id, space.spaceId) }
                },
            )
        }
    }

    private fun confirmUninstall(component: String, space: ComponentSpace) {
        host.dialogs.confirm(
            context.getString(R.string.uninstall_title, component),
            context.getString(R.string.uninstall_message, component, space.spaceName),
            context.getString(R.string.uninstall),
            danger = true
        ) { host.ifIdle { uninstallComponent(id, space.spaceId) } }
    }
}

private class SpaceInstallRow(private val context: Context) : Holder {
    private val name = context.label(medium = true)
    private val status = context.caption()
    private var onLogin: () -> Unit = {}
    private var onAccounts: () -> Unit = {}
    private var onAction: () -> Unit = {}
    private val login = context.button(context.getString(R.string.component_login_google)) {
        onLogin()
    }
    private val accounts = context.button(context.getString(R.string.component_accounts)) {
        onAccounts()
    }
    private val action = context.button("") { onAction() }
    private val auth = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(login, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(8) })
        addView(accounts, LinearLayout.LayoutParams(0, -2, 1f))
    }
    private val footer = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        addView(action, LinearLayout.LayoutParams(-2, -2))
    }
    override val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_panel)
        val p = context.dp(12)
        setPadding(p, p, p, p)
        addView(context.column(name, status))
        addView(auth, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
    }

    fun bind(
        component: String,
        space: ComponentSpace,
        authSupported: Boolean,
        downloaded: Boolean,
        ready: Boolean,
        onLogin: () -> Unit,
        onAccounts: () -> Unit,
        onAction: () -> Unit,
    ) {
        this.onLogin = onLogin
        this.onAccounts = onAccounts
        this.onAction = onAction
        name.text = space.spaceName
        status.text = when {
            !space.installed -> context.getString(R.string.component_space_missing)
            space.installedVersionName != null ->
                context.getString(R.string.component_space_version, space.installedVersionName)
            else -> context.getString(R.string.component_space_installed)
        }
        status.setTextColor(context.color(if (space.installed) R.color.ok else R.color.text_dim))
        val hasAccount = authSupported && space.installed
        auth.show(hasAccount)
        login.enable(hasAccount && ready)
        accounts.enable(hasAccount && ready)
        login.contentDescription =
            context.getString(R.string.component_login_description, space.spaceName)
        accounts.contentDescription =
            context.getString(R.string.component_accounts_description, space.spaceName)
        action.relabel(context.getString(if (space.installed) R.string.uninstall else R.string.install))
        action.contentDescription = context.getString(
            if (space.installed) R.string.uninstall_description else R.string.install_description,
            component, space.spaceName
        )
        action.enable(ready && (space.installed || downloaded))
    }
}
