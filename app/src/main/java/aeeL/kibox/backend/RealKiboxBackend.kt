package aeeL.kibox.backend

import aeeL.kibox.R
import aeeL.kibox.container.BlackBoxEngine
import aeeL.kibox.container.BoxEngine
import aeeL.kibox.container.CopyError
import aeeL.kibox.container.CopyResult
import aeeL.kibox.container.CreateSpaceResult
import aeeL.kibox.container.DEFAULT_SPACE_ID
import aeeL.kibox.container.DeleteSpaceResult
import aeeL.kibox.container.PlayStatsStore
import aeeL.kibox.container.SpaceError
import aeeL.kibox.container.resolveSelectedSpaceId
import aeeL.kibox.game.GameCatalog
import aeeL.kibox.game.GameInfo
import aeeL.kibox.ui.GameCard
import aeeL.kibox.ui.GamePage
import aeeL.kibox.ui.KiboxBackend
import aeeL.kibox.ui.KiboxUiState
import aeeL.kibox.ui.Mode
import aeeL.kibox.ui.Note
import aeeL.kibox.ui.PackageState
import aeeL.kibox.ui.PlayStats as UiPlayStats
import aeeL.kibox.ui.SettingValue
import aeeL.kibox.ui.SpaceCard
import aeeL.kibox.ui.Tone
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Kibox backend used by the launcher UI. It owns the container through
 * [BoxEngine] and publishes every visible state through one [StateFlow].
 *
 * Actions are called on the main thread. Long work (clone reads, installs,
 * copy, space deletion) runs through the engine's IO dispatcher, while all
 * state mutations stay on the main thread's immediate dispatcher so the
 * published state is always consistent and [Note] instances stay fresh.
 *
 * Phase 1 covers the container and spaces. Mods and components are reported
 * as not installed until their package stores are added in later phases.
 */
class RealKiboxBackend(context: Context) : KiboxBackend {

    private val appContext = context.applicationContext ?: context
    private val engine: BoxEngine = BlackBoxEngine(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(KiboxUiState())
    override val state: StateFlow<KiboxUiState> = _state.asStateFlow()

    private var mode: Mode = Mode.Home
    private var busy = false
    private var note: Note? = null
    private var updateCheckRunning = false
    private var deviceInstalled: Map<String, Boolean> = emptyMap()
    private var gamePage: GamePage? = null

    private val selectedSpaces: MutableMap<String, Int> = loadSelectedSpaces()

    private var refreshActive = false
    private var refreshPending = false

    private fun gameCard(info: GameInfo) = GameCard(
        id = info.id,
        displayName = info.displayName,
        packageName = info.packageName,
        deviceInstalled = deviceInstalled[info.id] == true,
        mod = PackageState.NotInstalled
    )

    private fun publish() {
        val cards = GameCatalog.games.map(::gameCard)
        val page = gamePage?.let { current ->
            val fresh = cards.firstOrNull { it.id == current.game.id }
            if (fresh != null) current.copy(game = fresh) else current
        }
        _state.value = _state.value.copy(
            mode = mode,
            busy = busy,
            note = note,
            games = cards,
            game = if (mode is Mode.Game) page else null,
            components = emptyList(),
            updateCheckRunning = updateCheckRunning
        )
    }

    private fun setNote(tone: Tone, text: String) {
        note = Note(tone, text)
    }

    private data class LoadedPage(
        val gameId: String,
        val selectedSpaceId: Int,
        val spaces: List<SpaceCard>,
        val playStats: UiPlayStats?,
        val spacesFailed: Boolean
    )

    private data class Snapshot(
        val deviceInstalled: Map<String, Boolean>,
        val page: LoadedPage?
    )

    override fun refresh() {
        requestRefresh()
    }

    private fun requestRefresh() {
        if (busy) {
            refreshPending = true
            return
        }
        if (refreshActive) {
            refreshPending = true
            return
        }
        refreshActive = true
        scope.launch {
            try {
                while (true) {
                    refreshPending = false
                    val requestedMode = mode
                    val snapshot = loadSnapshot(requestedMode)
                    if (busy) {
                        refreshPending = true
                        break
                    }
                    if (mode != requestedMode) {
                        refreshPending = true
                        continue
                    }
                    applySnapshot(snapshot)
                    publish()
                    if (!refreshPending) {
                        break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Refresh failed", t)
            } finally {
                refreshActive = false
            }
        }
    }

    private suspend fun loadSnapshot(requestedMode: Mode): Snapshot {
        val installed = withContext(Dispatchers.IO) {
            GameCatalog.games.associate { it.id to engine.isGameInstalled(it.packageName) }
        }
        val spaces = engine.listSpaces()
        var page: LoadedPage? = null
        if (requestedMode is Mode.Game) {
            val info = GameCatalog.byId(requestedMode.gameId)
            if (info != null) {
                if (spaces == null) {
                    page = LoadedPage(
                        gameId = info.id,
                        selectedSpaceId = selectedSpaces[info.id] ?: DEFAULT_SPACE_ID,
                        spaces = emptyList(),
                        playStats = null,
                        spacesFailed = true
                    )
                } else {
                    val selected = resolveSelectedSpaceId(selectedSpaces[info.id], spaces)
                    val cards = spaces.map { space ->
                        val cloneInstalled =
                            engine.isCloneInstalled(info.packageName, space.id)
                        val needsUpdate = if (cloneInstalled) {
                            try {
                                engine.cloneNeedsUpdate(info.packageName, space.id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                // An unreadable clone record counts as outdated.
                                true
                            }
                        } else {
                            false
                        }
                        SpaceCard(
                            id = space.id,
                            name = space.name,
                            isDefault = space.isDefault,
                            cloneInstalled = cloneInstalled,
                            cloneNeedsUpdate = needsUpdate,
                            running = engine.isRunning(info.packageName, space.id),
                            modEnabled = false
                        )
                    }
                    page = LoadedPage(
                        gameId = info.id,
                        selectedSpaceId = selected,
                        spaces = cards,
                        playStats = readPlayStats(info.id, selected),
                        spacesFailed = false
                    )
                }
            }
        }
        return Snapshot(installed, page)
    }

    private fun applySnapshot(snapshot: Snapshot) {
        deviceInstalled = snapshot.deviceInstalled
        if (mode !is Mode.Game) {
            gamePage = null
            return
        }
        val page = snapshot.page
        if (page == null) {
            gamePage = null
            return
        }
        val info = GameCatalog.byId(page.gameId) ?: return
        val selectionChanged = selectedSpaces[page.gameId] != page.selectedSpaceId
        selectedSpaces[page.gameId] = page.selectedSpaceId
        if (selectionChanged) {
            persistSelection(page.gameId, page.selectedSpaceId)
        }
        gamePage = GamePage(
            game = gameCard(info),
            spaces = page.spaces,
            selectedSpaceId = page.selectedSpaceId,
            playStats = page.playStats,
            modSettings = emptyList(),
            modEnabled = false
        )
        if (page.spacesFailed) {
            setNote(Tone.ERR, appContext.getString(R.string.spaces_load_failed))
        }
    }

    private suspend fun readPlayStats(gameId: String, spaceId: Int): UiPlayStats? =
        withContext(Dispatchers.IO) {
            PlayStatsStore.forGameSpace(appContext, gameId, spaceId).read()
                ?.let { UiPlayStats(it.totalMillis, it.sinceEpochMillis) }
        }

    override fun openGame(gameId: String) {
        if (GameCatalog.byId(gameId) == null) {
            return
        }
        mode = Mode.Game(gameId)
        gamePage = null
        note = null
        publish()
        requestRefresh()
    }

    override fun openComponents() {
        mode = Mode.Components
        gamePage = null
        note = null
        publish()
        requestRefresh()
    }

    override fun back() {
        if (mode == Mode.Home) {
            return
        }
        mode = Mode.Home
        gamePage = null
        note = null
        publish()
        requestRefresh()
    }

    override fun selectSpace(spaceId: Int) {
        if (busy) {
            return
        }
        val currentMode = mode as? Mode.Game ?: return
        val page = gamePage ?: return
        if (page.spaces.none { it.id == spaceId }) {
            return
        }
        selectedSpaces[currentMode.gameId] = spaceId
        persistSelection(currentMode.gameId, spaceId)
        note = null
        gamePage = page.copy(selectedSpaceId = spaceId, playStats = null)
        publish()
        scope.launch {
            val stats = readPlayStats(currentMode.gameId, spaceId)
            val activeMode = mode as? Mode.Game
            val activePage = gamePage
            if (!busy &&
                activeMode?.gameId == currentMode.gameId &&
                activePage != null &&
                activePage.selectedSpaceId == spaceId &&
                selectedSpaces[currentMode.gameId] == spaceId
            ) {
                gamePage = activePage.copy(playStats = stats)
                publish()
            }
        }
    }

    override fun play(spaceId: Int) = runBusy {
        val currentMode = mode as? Mode.Game ?: return@runBusy
        val info = GameCatalog.byId(currentMode.gameId) ?: return@runBusy
        val device = withContext(Dispatchers.IO) {
            engine.isGameInstalled(info.packageName)
        }
        val clone = engine.isCloneInstalled(info.packageName, spaceId)
        if (!device && !clone) {
            setNote(Tone.WARN, appContext.getString(R.string.box_missing, info.displayName))
            publish()
            return@runBusy
        }
        if (spaceId != DEFAULT_SPACE_ID && !engine.spaceExists(spaceId)) {
            setNote(Tone.ERR, appContext.getString(R.string.spaces_gone))
            publish()
            return@runBusy
        }
        // One shared pool of proxy process slots: stop every other game and
        // space before preparing or launching this one.
        engine.stopOtherGuests(
            GameCatalog.games.map { it.packageName },
            info.packageName,
            spaceId
        )
        if (!prepare(info.packageName, spaceId)) {
            setNote(
                Tone.ERR,
                appContext.getString(R.string.box_prepare_failed, info.displayName)
            )
            publish()
            return@runBusy
        }
        val launched = try {
            engine.launch(info.packageName, spaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            false
        }
        if (launched) {
            setNote(
                Tone.OK,
                appContext.getString(R.string.box_running, spaceName(spaceId))
            )
        } else {
            setNote(
                Tone.ERR,
                appContext.getString(R.string.box_launch_failed, info.displayName)
            )
        }
        publish()
    }

    /**
     * Brings the clone of [packageName] in [spaceId] up to date, retrying a
     * transient install failure like the old single-game controller did. A
     * Play Store update changes the version code or base APK path; installing
     * over the clone keeps its data, like a normal app update.
     */
    private suspend fun prepare(packageName: String, spaceId: Int): Boolean {
        for (attempt in 1..INSTALL_ATTEMPTS) {
            if (attempt > 1) {
                delay(RETRY_DELAY_MS)
            }
            val needs = try {
                engine.cloneNeedsUpdate(packageName, spaceId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // An unreadable clone record is a reason to install.
                true
            }
            if (!needs) {
                return true
            }
            val installed = try {
                engine.install(packageName, spaceId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                false
            }
            if (installed) {
                return true
            }
        }
        return false
    }

    override fun createSpace() = runBusy {
        when (val result = engine.createSpace()) {
            is CreateSpaceResult.Created -> {
                val currentMode = mode as? Mode.Game
                if (currentMode != null) {
                    selectedSpaces[currentMode.gameId] = result.space.id
                    persistSelection(currentMode.gameId, result.space.id)
                }
                setNote(
                    Tone.OK,
                    appContext.getString(R.string.spaces_created, result.space.name)
                )
                publish()
            }
            is CreateSpaceResult.Failed -> {
                setNote(Tone.ERR, appContext.getString(R.string.spaces_create_failed))
                publish()
            }
        }
    }

    override fun deleteSpace(spaceId: Int) = runBusy {
        val name = spaceName(spaceId)
        val currentMode = mode as? Mode.Game
        when (val result = engine.deleteSpace(spaceId)) {
            DeleteSpaceResult.Deleted -> {
                if (currentMode != null &&
                    selectedSpaces[currentMode.gameId] == spaceId
                ) {
                    selectedSpaces[currentMode.gameId] = DEFAULT_SPACE_ID
                    persistSelection(currentMode.gameId, DEFAULT_SPACE_ID)
                    gamePage = gamePage?.copy(
                        selectedSpaceId = DEFAULT_SPACE_ID,
                        playStats = null
                    )
                }
                setNote(Tone.OK, appContext.getString(R.string.spaces_deleted, name))
                publish()
            }
            is DeleteSpaceResult.Failed -> {
                val message = if (result.error == SpaceError.SPACE_NOT_FOUND) {
                    appContext.getString(R.string.spaces_gone)
                } else {
                    appContext.getString(R.string.spaces_delete_failed, name)
                }
                setNote(Tone.ERR, message)
                publish()
            }
        }
    }

    override fun copySpaceData(sourceId: Int, targetId: Int) = runBusy {
        val currentMode = mode as? Mode.Game ?: return@runBusy
        val info = GameCatalog.byId(currentMode.gameId) ?: return@runBusy
        val targetName = spaceName(targetId)
        val result = engine.copySpaceData(
            info.packageName, sourceId, targetId
        ) { _ ->
            // The launcher contract has no copy progress field yet; the copy
            // still shows through the global busy state.
        }
        when (result) {
            is CopyResult.Success -> {
                setNote(Tone.OK, appContext.getString(R.string.spaces_copied, targetName))
            }
            is CopyResult.Failed -> {
                val message = if (result.error == CopyError.SPACE_NOT_FOUND) {
                    appContext.getString(R.string.spaces_gone)
                } else {
                    appContext.getString(R.string.spaces_copy_failed, targetName)
                }
                setNote(Tone.ERR, message)
            }
        }
        publish()
    }

    override fun checkUpdates() {
        if (updateCheckRunning || busy) {
            return
        }
        updateCheckRunning = true
        publish()
        scope.launch {
            try {
                // The package index arrives with the mod and component
                // pipelines (Phases 2 and 3); until then there is nothing to
                // fetch, but the button still reports back to the user.
                setNote(Tone.OK, appContext.getString(R.string.update_none))
            } finally {
                updateCheckRunning = false
                publish()
            }
        }
    }

    // Mods and components are stubbed until Phases 2 and 3.
    override fun downloadMod() = unavailable()
    override fun updateMod() = unavailable()
    override fun removeMod() = unavailable()
    override fun setModEnabled(enabled: Boolean) = unavailable()
    override fun setModSetting(key: String, value: SettingValue) = unavailable()
    override fun downloadComponent(id: String) = unavailable()
    override fun updateComponent(id: String) = unavailable()
    override fun installComponent(id: String, spaceId: Int) = unavailable()
    override fun uninstallComponent(id: String, spaceId: Int) = unavailable()

    private fun unavailable() {
        if (busy) {
            return
        }
        setNote(Tone.WARN, appContext.getString(R.string.not_available))
        publish()
    }

    /**
     * Runs one serialized operation with the global busy flag set. Only one
     * operation runs at a time; the UI disables its controls while busy, and
     * the flag is re-checked here so a late callback cannot overlap.
     */
    private fun runBusy(block: suspend () -> Unit) {
        if (busy) {
            return
        }
        busy = true
        note = null
        publish()
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Operation failed", t)
                setNote(Tone.ERR, appContext.getString(R.string.action_failed))
            } finally {
                busy = false
                publish()
                requestRefresh()
            }
        }
    }

    private fun spaceName(spaceId: Int): String =
        gamePage?.spaces?.firstOrNull { it.id == spaceId }?.name
            ?: if (spaceId == DEFAULT_SPACE_ID) {
                "Default"
            } else {
                appContext.getString(R.string.space_numbered, spaceId)
            }

    private fun loadSelectedSpaces(): MutableMap<String, Int> {
        val map = HashMap<String, Int>()
        for (game in GameCatalog.games) {
            val key = PREF_SPACE_PREFIX + game.id
            if (prefs.contains(key)) {
                map[game.id] = prefs.getInt(key, DEFAULT_SPACE_ID)
            }
        }
        return map
    }

    private fun persistSelection(gameId: String, spaceId: Int) {
        prefs.edit().putInt(PREF_SPACE_PREFIX + gameId, spaceId).apply()
    }

    private companion object {
        const val TAG = "KiboxBackend"
        const val PREFS_NAME = "kibox"
        const val PREF_SPACE_PREFIX = "space_"
        const val INSTALL_ATTEMPTS = 6
        const val RETRY_DELAY_MS = 1000L
    }
}
