package aeeL.kibox.backend

import aeeL.kibox.R
import aeeL.kibox.components.ComponentAccounts
import aeeL.kibox.components.ComponentIndex
import aeeL.kibox.components.ComponentPackageInfo
import aeeL.kibox.components.ComponentPackageManager
import aeeL.kibox.components.ComponentStore
import aeeL.kibox.container.BlackBoxEngine
import aeeL.kibox.container.BoxEngine
import aeeL.kibox.container.CopyError
import aeeL.kibox.container.CopyResult
import aeeL.kibox.container.CreateSpaceResult
import aeeL.kibox.container.DEFAULT_SPACE_ID
import aeeL.kibox.container.DeleteSpaceResult
import aeeL.kibox.container.PlayStatsStore
import aeeL.kibox.container.SpaceArchiveError
import aeeL.kibox.container.SpaceArchiveResult
import aeeL.kibox.container.SpaceError
import aeeL.kibox.container.SpaceInfo
import aeeL.kibox.container.resolveSelectedSpaceId
import aeeL.kibox.game.GameCatalog
import aeeL.kibox.game.GameInfo
import aeeL.kibox.mods.ModIndex
import aeeL.kibox.mods.ModIndexStore
import aeeL.kibox.mods.ModManifest
import aeeL.kibox.mods.ModPackageException
import aeeL.kibox.mods.ModPackageInfo
import aeeL.kibox.mods.ModPackageManager
import aeeL.kibox.mods.ModSettingSpec
import aeeL.kibox.mods.ModStore
import aeeL.kibox.mods.cleanupLegacyMirror
import aeeL.kibox.ui.ComponentCard
import aeeL.kibox.ui.ComponentSpace
import aeeL.kibox.ui.GameCard
import aeeL.kibox.ui.GamePage
import aeeL.kibox.ui.KiboxBackend
import aeeL.kibox.ui.KiboxUiState
import aeeL.kibox.ui.Mode
import aeeL.kibox.ui.ModSettingValue
import aeeL.kibox.ui.Note
import aeeL.kibox.ui.PackageState
import aeeL.kibox.ui.Phase
import aeeL.kibox.ui.PlayStats as UiPlayStats
import aeeL.kibox.ui.SettingValue
import aeeL.kibox.ui.SpaceCard
import aeeL.kibox.ui.Tone
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import java.io.IOException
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
 * Mods and components are optional downloadable packages: the index and
 * archives are cached on disk, verified by sha256, and restored without a
 * network request when internal storage was cleared by a full uninstall.
 * Components are extracted APKs installed per space through the engine.
 */
class RealKiboxBackend(context: Context) : KiboxBackend {

    private val appContext = context.applicationContext ?: context
    private val engine: BoxEngine = BlackBoxEngine(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val modStore = ModStore(appContext.filesDir, appContext.cacheDir)
    private val indexStore = ModIndexStore(appContext.filesDir)
    private val externalFilesDir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
    private val packagesDir = File(externalFilesDir, "packages")
    private val packageManager = ModPackageManager(
        appContext.filesDir,
        appContext.cacheDir,
        packagesDir,
    )
    private val componentStore = ComponentStore(appContext.filesDir)
    private val componentPackageManager = ComponentPackageManager(
        appContext.filesDir,
        packagesDir,
    )
    private var packageIndex: Map<String, ModPackageInfo> = emptyMap()
    private var componentIndex: Map<String, ComponentPackageInfo> = emptyMap()
    private var activeComponents: Map<String, ComponentStore.ActiveComponent> = emptyMap()
    private var componentSpaces: List<LoadedComponentSpace> = emptyList()
    private var lastSpaces: List<SpaceInfo> = emptyList()
    private var installedMods: Map<String, ModManifest> = emptyMap()
    private val liveModStates = HashMap<String, PackageState>()
    private val liveComponentStates = HashMap<String, PackageState>()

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

    init {
        scope.launch {
            val cachedText = withContext(Dispatchers.IO) { indexStore.readCachedText() }
            val cachedIndex = cachedText?.let { parseIndex(it) }
            val cachedComponents = cachedText?.let { parseComponentIndex(it) }
            if (cachedIndex != null) {
                packageIndex = cachedIndex
            }
            if (cachedComponents != null) {
                componentIndex = cachedComponents
            }
            withContext(Dispatchers.IO) {
                cleanupLegacyMirror(File(LEGACY_MIRROR_PACKAGES_DIR))
                packageManager.restoreCached(packageIndex)
                componentPackageManager.restoreCached(componentIndex)
                installedMods = readInstalledMods()
                activeComponents = componentStore.readAll(componentIndex.keys)
            }
            publish()
            reconcileEnabledComponents()
            if (System.currentTimeMillis() - prefs.getLong(PREF_INDEX_CHECK_MS, 0L) >=
                INDEX_CHECK_INTERVAL_MS
            ) {
                val fresh = loadFreshIndex()
                if (fresh != null) {
                    withContext(Dispatchers.IO) {
                        packageManager.restoreCached(fresh.mods)
                        componentPackageManager.restoreCached(fresh.components)
                        installedMods = readInstalledMods()
                        activeComponents = componentStore.readAll(componentIndex.keys)
                    }
                    publish()
                    reconcileEnabledComponents()
                }
            }
        }
    }

    private fun gameCard(info: GameInfo): GameCard {
        val installed = installedMods[info.modId]
        val latest = packageIndex[info.modId]
        val state = liveModStates[info.modId]
            ?: if (installed != null) PackageState.Idle else PackageState.NotInstalled
        return GameCard(
            id = info.id,
            displayName = info.displayName,
            packageName = info.packageName,
            deviceInstalled = deviceInstalled[info.id] == true,
            mod = state,
            modVersionName = installed?.versionName,
            modLatestVersionName = latest?.versionName,
            updateAvailable = installed != null && latest != null &&
                latest.versionCode > installed.versionCode,
        )
    }

    private fun componentCard(info: ComponentPackageInfo): ComponentCard {
        val active = activeComponents[info.id]
        val state = liveComponentStates[info.id]
            ?: if (active != null) PackageState.Idle else PackageState.NotInstalled
        val apkPackage = active?.manifest?.apks?.firstOrNull()?.packageName
        val authSupported = ComponentAccounts.packageName(info.id, active?.manifest) != null
        val spaces = componentSpaces.map { space ->
            val version = apkPackage?.let { space.installedVersions[it] }
            ComponentSpace(
                spaceId = space.id,
                spaceName = space.name,
                installed = version != null,
                installedVersionName = version,
            )
        }
        val localUpdate = if (active != null && info.versionCode <= active.manifest.versionCode) {
            componentPackageManager.findLocalUpdate(info.id, active.manifest.versionCode)
        } else {
            null
        }
        return ComponentCard(
            id = info.id,
            name = info.name,
            description = info.description,
            state = state,
            versionName = active?.manifest?.versionName,
            latestVersionName = info.versionName,
            updateAvailable = active != null &&
                (info.versionCode > active.manifest.versionCode || localUpdate != null),
            spaces = spaces,
            notes = info.notes,
            authSupported = authSupported,
            enabled = isComponentEnabled(info.id),
        )
    }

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
            components = componentIndex.values.map(::componentCard),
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
        val spacesFailed: Boolean,
        val modEnabled: Boolean,
        val modSettings: List<ModSettingValue>,
    )

    private data class LoadedComponentSpace(
        val id: Int,
        val name: String,
        val installedVersions: Map<String, String?>,
    )

    private data class Snapshot(
        val deviceInstalled: Map<String, Boolean>,
        val installedMods: Map<String, ModManifest>,
        val activeComponents: Map<String, ComponentStore.ActiveComponent>,
        val spaces: List<SpaceInfo>,
        val componentSpaces: List<LoadedComponentSpace>,
        val page: LoadedPage?,
    )

    private data class ModPageData(
        val enabledBySpace: Map<Int, Boolean>,
        val selectedEnabled: Boolean,
        val selectedSettings: List<ModSettingValue>,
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
        val mods = withContext(Dispatchers.IO) { readInstalledMods() }
        val active = withContext(Dispatchers.IO) {
            componentStore.readAll(componentIndex.keys)
        }
        val spaces = engine.listSpaces()
        var componentSpaces = emptyList<LoadedComponentSpace>()
        if (requestedMode is Mode.Components && spaces != null) {
            val packages = active.values
                .flatMap { it.manifest.apks }
                .map { it.packageName }
                .distinct()
            componentSpaces = spaces.map { space ->
                val versions = LinkedHashMap<String, String?>()
                for (packageName in packages) {
                    versions[packageName] = engine.componentVersionName(packageName, space.id)
                }
                LoadedComponentSpace(space.id, space.name, versions)
            }
        }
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
                        spacesFailed = true,
                        modEnabled = false,
                        modSettings = emptyList(),
                    )
                } else {
                    val selected = resolveSelectedSpaceId(selectedSpaces[info.id], spaces)
                    val modData = withContext(Dispatchers.IO) {
                        val manifest = modStore.activePackage(info.modId)?.manifest
                        ModPageData(
                            enabledBySpace = spaces.associate {
                                it.id to modStore.isEnabled(info.modId, it.id)
                            },
                            selectedEnabled = modStore.isEnabled(info.modId, selected),
                            selectedSettings = manifest?.let { toUiSettings(it, selected) }
                                ?: emptyList(),
                        )
                    }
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
                            modEnabled = modData.enabledBySpace[space.id] == true,
                        )
                    }
                    page = LoadedPage(
                        gameId = info.id,
                        selectedSpaceId = selected,
                        spaces = cards,
                        playStats = readPlayStats(info.id, selected),
                        spacesFailed = false,
                        modEnabled = modData.selectedEnabled,
                        modSettings = modData.selectedSettings,
                    )
                }
            }
        }
        return Snapshot(
            deviceInstalled = installed,
            installedMods = mods,
            activeComponents = active,
            spaces = spaces.orEmpty(),
            componentSpaces = componentSpaces,
            page = page,
        )
    }

    private fun applySnapshot(snapshot: Snapshot) {
        deviceInstalled = snapshot.deviceInstalled
        installedMods = snapshot.installedMods
        activeComponents = snapshot.activeComponents
        lastSpaces = snapshot.spaces
        componentSpaces = snapshot.componentSpaces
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
            modSettings = page.modSettings,
            modEnabled = page.modEnabled,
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
        gamePage = page.copy(
            selectedSpaceId = spaceId,
            playStats = null,
            modEnabled = false,
            modSettings = emptyList(),
        )
        publish()
        scope.launch {
            val info = GameCatalog.byId(currentMode.gameId)
            val stats = readPlayStats(currentMode.gameId, spaceId)
            val modData = if (info != null) withContext(Dispatchers.IO) {
                val manifest = modStore.activePackage(info.modId)?.manifest
                Pair(
                    modStore.isEnabled(info.modId, spaceId),
                    manifest?.let { toUiSettings(it, spaceId) } ?: emptyList(),
                )
            } else {
                Pair(false, emptyList<ModSettingValue>())
            }
            val activeMode = mode as? Mode.Game
            val activePage = gamePage
            if (!busy &&
                activeMode?.gameId == currentMode.gameId &&
                activePage != null &&
                activePage.selectedSpaceId == spaceId &&
                selectedSpaces[currentMode.gameId] == spaceId
            ) {
                gamePage = activePage.copy(
                    playStats = stats,
                    modEnabled = modData.first,
                    modSettings = modData.second,
                )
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
        ensureEnabledComponentsForSpace(spaceId)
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
                ensureEnabledComponentsForSpace(result.space.id)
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

    override fun exportSpaceData(gameId: String, spaceId: Int, uri: Uri) = runBusy {
        val info = GameCatalog.byId(gameId) ?: return@runBusy
        val targetName = spaceName(spaceId)
        val result = withContext(Dispatchers.IO) {
            val stream = try {
                appContext.contentResolver.openOutputStream(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                null
            } ?: return@withContext SpaceArchiveResult.Failed(
                SpaceArchiveError.IO_ERROR,
                "Cannot open output"
            )
            try {
                engine.exportSpaceData(info.packageName, spaceId, stream)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                SpaceArchiveResult.Failed(SpaceArchiveError.IO_ERROR, t.message)
            } finally {
                try {
                    stream.close()
                } catch (ignored: Throwable) {
                    // The archive is already written; closing again is harmless.
                }
            }
        }
        when (result) {
            is SpaceArchiveResult.Success -> setNote(
                Tone.OK,
                appContext.getString(R.string.space_exported, targetName)
            )
            is SpaceArchiveResult.Failed -> {
                if (result.error == SpaceArchiveError.SPACE_NOT_FOUND) {
                    setNote(Tone.WARN, appContext.getString(R.string.spaces_gone))
                } else {
                    setNote(Tone.ERR, appContext.getString(R.string.space_export_failed))
                }
            }
        }
        publish()
    }

    override fun importSpaceData(gameId: String, spaceId: Int, uri: Uri) = runBusy {
        val info = GameCatalog.byId(gameId) ?: return@runBusy
        val targetName = spaceName(spaceId)
        val result = withContext(Dispatchers.IO) {
            val stream = try {
                appContext.contentResolver.openInputStream(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                null
            } ?: return@withContext SpaceArchiveResult.Failed(
                SpaceArchiveError.IO_ERROR,
                "Cannot open input"
            )
            try {
                engine.importSpaceData(info.packageName, spaceId, stream)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                SpaceArchiveResult.Failed(SpaceArchiveError.IO_ERROR, t.message)
            } finally {
                try {
                    stream.close()
                } catch (ignored: Throwable) {
                    // The archive is already read; closing again is harmless.
                }
            }
        }
        when (result) {
            is SpaceArchiveResult.Success -> setNote(
                Tone.OK,
                appContext.getString(R.string.space_imported, targetName)
            )
            is SpaceArchiveResult.Failed -> when (result.error) {
                SpaceArchiveError.SPACE_NOT_FOUND ->
                    setNote(Tone.WARN, appContext.getString(R.string.spaces_gone))
                SpaceArchiveError.INVALID_ARCHIVE ->
                    setNote(Tone.ERR, appContext.getString(R.string.space_import_invalid))
                SpaceArchiveError.IO_ERROR ->
                    setNote(Tone.ERR, appContext.getString(R.string.space_import_failed, targetName))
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
                val fresh = loadFreshIndex()
                if (fresh == null) {
                    setNote(Tone.ERR, appContext.getString(R.string.update_failed))
                } else {
                    withContext(Dispatchers.IO) {
                        packageManager.restoreCached(fresh.mods)
                        componentPackageManager.restoreCached(fresh.components)
                        installedMods = readInstalledMods()
                        activeComponents = componentStore.readAll(componentIndex.keys)
                    }
                    val modUpdates = GameCatalog.games.count { info ->
                        val latest = fresh.mods[info.modId] ?: return@count false
                        val current = installedMods[info.modId] ?: return@count false
                        latest.versionCode > current.versionCode
                    }
                    val componentUpdates = componentIndex.values.count { info ->
                        val current = activeComponents[info.id] ?: return@count false
                        info.versionCode > current.manifest.versionCode ||
                            componentPackageManager.findLocalUpdate(
                                info.id,
                                current.manifest.versionCode,
                            ) != null
                    }
                    val updates = modUpdates + componentUpdates
                    setNote(
                        Tone.OK,
                        if (updates > 0) {
                            appContext.getString(R.string.update_found, updates)
                        } else {
                            appContext.getString(R.string.update_none)
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Update check failed", t)
                setNote(Tone.ERR, appContext.getString(R.string.update_failed))
            } finally {
                updateCheckRunning = false
                publish()
                requestRefresh()
            }
        }
    }

    override fun downloadMod() = installMod()
    override fun updateMod() = installMod()

    override fun removeMod() = runBusy {
        val currentMode = mode as? Mode.Game ?: return@runBusy
        val info = GameCatalog.byId(currentMode.gameId) ?: return@runBusy
        withContext(Dispatchers.IO) { packageManager.remove(info.modId) }
        liveModStates.remove(info.modId)
        installedMods = withContext(Dispatchers.IO) { readInstalledMods() }
        setNote(Tone.OK, appContext.getString(R.string.mod_removed_note, info.displayName))
        publish()
    }

    override fun setModEnabled(enabled: Boolean) = runBusy {
        val currentMode = mode as? Mode.Game ?: return@runBusy
        val info = GameCatalog.byId(currentMode.gameId) ?: return@runBusy
        val page = gamePage ?: return@runBusy
        val spaceId = page.selectedSpaceId
        withContext(Dispatchers.IO) { modStore.setEnabled(info.modId, spaceId, enabled) }
        gamePage = page.copy(
            modEnabled = enabled,
            spaces = page.spaces.map { space ->
                if (space.id == spaceId) space.copy(modEnabled = enabled) else space
            },
        )
        publish()
    }

    override fun setModSetting(key: String, value: SettingValue) = runBusy {
        val currentMode = mode as? Mode.Game ?: return@runBusy
        val info = GameCatalog.byId(currentMode.gameId) ?: return@runBusy
        val page = gamePage ?: return@runBusy
        val spaceId = page.selectedSpaceId
        val encoded = when (value) {
            is SettingValue.Toggle -> if (value.on) "1" else "0"
            is SettingValue.Number -> value.value.toString()
        }
        val settings = withContext(Dispatchers.IO) {
            modStore.setSetting(info.modId, spaceId, key, encoded)
            installedMods[info.modId]?.let { toUiSettings(it, spaceId) }
        }
        if (settings != null) {
            gamePage = page.copy(modSettings = settings)
        }
        publish()
    }

    override fun downloadComponent(id: String) = installComponentPackage(id)
    override fun updateComponent(id: String) = installComponentPackage(id)

    private fun installComponentPackage(id: String) = runBusy {
        val current = activeComponents[id]
        val currentVersion = current?.manifest?.versionCode ?: 0L
        var entry = componentIndex[id]
        val localUpdate = componentPackageManager.findLocalUpdate(id, currentVersion)
        if ((entry == null || entry.versionCode <= currentVersion) && localUpdate == null) {
            val fresh = loadFreshIndex()
            if (fresh != null) {
                activeComponents = withContext(Dispatchers.IO) {
                    componentStore.readAll(componentIndex.keys)
                }
                entry = fresh.components[id] ?: entry
            }
        }
        val useLocal = localUpdate != null &&
            localUpdate.versionCode > (entry?.versionCode ?: Long.MIN_VALUE)
        if (entry == null && !useLocal) {
            setNote(Tone.WARN, appContext.getString(R.string.component_unavailable))
            publish()
            return@runBusy
        }
        val target: ComponentPackageInfo
        val localArchive: File?
        if (useLocal) {
            val local = localUpdate ?: return@runBusy
            val info = try {
                withContext(Dispatchers.IO) {
                    componentPackageManager.localUpdateInfo(id, local.archive)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Manual component package failed for $id", t)
                liveComponentStates[id] = PackageState.Failed(
                    t.message ?: appContext.getString(R.string.component_install_failed),
                    true,
                )
                publish()
                return@runBusy
            }
            if (info.minKiboxVersion > hostVersionCode()) {
                setNote(Tone.WARN, appContext.getString(R.string.component_needs_host))
                publish()
                return@runBusy
            }
            target = info
            localArchive = local.archive
        } else {
            val indexed = entry ?: return@runBusy
            if (indexed.minKiboxVersion > hostVersionCode()) {
                setNote(Tone.WARN, appContext.getString(R.string.component_needs_host))
                publish()
                return@runBusy
            }
            target = indexed
            localArchive = null
        }
        val componentId = target.id
        liveComponentStates[componentId] = if (localArchive != null) {
            PackageState.Downloading(Phase.EXTRACTING, target.size, target.size)
        } else {
            PackageState.Downloading(Phase.DOWNLOADING, 0L, target.size)
        }
        publish()
        try {
            if (localArchive != null) {
                withContext(Dispatchers.IO) {
                    componentPackageManager.extractAndActivate(target, localArchive)
                }
            } else {
                componentPackageManager.install(target) { state ->
                    withContext(Dispatchers.Main.immediate) {
                        liveComponentStates[componentId] = state
                        publish()
                    }
                }
            }
            liveComponentStates.remove(componentId)
            activeComponents = withContext(Dispatchers.IO) {
                componentStore.readAll(componentIndex.keys + componentId)
            }
            val installedActive = activeComponents[componentId]
            if (installedActive != null && isComponentEnabled(componentId)) {
                installComponentEverywhere(installedActive)
            }
            setNote(
                Tone.OK,
                appContext.getString(R.string.component_installed_note,
                    entry?.name ?: target.name)
            )
        } catch (e: CancellationException) {
            liveComponentStates.remove(componentId)
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Component install failed for $componentId", t)
            liveComponentStates[componentId] = PackageState.Failed(
                t.message ?: appContext.getString(R.string.component_install_failed),
                true,
            )
        }
        publish()
    }

    override fun setComponentEnabled(id: String, enabled: Boolean) = runBusy {
        val active = activeComponentFor(id)
        if (active == null) {
            setNote(Tone.WARN, appContext.getString(R.string.component_download_first_note))
            publish()
            return@runBusy
        }
        val name = active.manifest.name
        if (enabled) {
            prefs.edit().putBoolean(componentEnabledKey(id), true).apply()
            val installed = installComponentEverywhere(active)
            if (installed) {
                setNote(Tone.OK, appContext.getString(R.string.component_enabled_note, name))
            } else {
                setNote(Tone.ERR, appContext.getString(R.string.component_enable_failed, name))
            }
        } else {
            var removed = true
            val spaceIds = engine.listSpaces()?.map { it.id } ?: listOf(DEFAULT_SPACE_ID)
            for (spaceId in spaceIds) {
                for (apk in active.manifest.apks) {
                    val ok = try {
                        engine.uninstallComponent(apk.packageName, spaceId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        false
                    }
                    if (!ok) {
                        removed = false
                    }
                }
            }
            if (removed) {
                // Keep the enabled flag until every space is clean, so a
                // failed uninstall is retried instead of staying half-installed.
                prefs.edit().putBoolean(componentEnabledKey(id), false).apply()
                setNote(Tone.OK, appContext.getString(R.string.component_disabled_note, name))
            } else {
                setNote(Tone.ERR, appContext.getString(R.string.component_disable_failed, name))
            }
        }
        publish()
    }

    private suspend fun activeComponentFor(id: String): ComponentStore.ActiveComponent? =
        activeComponents[id] ?: withContext(Dispatchers.IO) {
            componentStore.activeComponent(id)
        }?.also { activeComponents = activeComponents + (id to it) }

    private suspend fun installComponentIntoSpace(
        active: ComponentStore.ActiveComponent,
        spaceId: Int,
    ): Boolean {
        var installed = true
        for (apk in active.manifest.apks) {
            val expectedVersion = apk.versionName ?: active.manifest.versionName
            if (engine.componentVersionName(apk.packageName, spaceId) == expectedVersion) {
                continue
            }
            val file = File(active.directory, apk.file)
            if (!file.isFile) {
                installed = false
                continue
            }
            val ok = try {
                engine.installComponentApk(file, apk.packageName, spaceId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                false
            }
            if (!ok) {
                installed = false
            }
        }
        return installed
    }

    /** Installs [active] into every existing space; returns true if all succeeded. */
    private suspend fun installComponentEverywhere(
        active: ComponentStore.ActiveComponent,
    ): Boolean {
        val spaces = engine.listSpaces() ?: return false
        var allOk = true
        for (space in spaces) {
            if (!installComponentIntoSpace(active, space.id)) {
                Log.w(TAG, "Failed to install component ${active.manifest.id} in space ${space.id}")
                allOk = false
            }
        }
        return allOk
    }

    private suspend fun ensureEnabledComponentsForSpace(spaceId: Int): Boolean {
        if (activeComponents.isEmpty()) {
            activeComponents = withContext(Dispatchers.IO) {
                componentStore.readAll(componentIndex.keys)
            }
        }
        var allOk = true
        for ((id, active) in activeComponents) {
            if (!isComponentEnabled(id)) {
                continue
            }
            if (!installComponentIntoSpace(active, spaceId)) {
                Log.w(TAG, "Failed to ensure component $id in space $spaceId")
                allOk = false
            }
        }
        return allOk
    }

    private suspend fun reconcileEnabledComponents() {
        if (activeComponents.isEmpty()) {
            return
        }
        for ((id, active) in activeComponents) {
            if (!isComponentEnabled(id)) {
                continue
            }
            installComponentEverywhere(active)
        }
    }

    override fun loginComponent(id: String, spaceId: Int) =
        launchComponentAccount(id, spaceId, login = true)

    override fun openComponentAccounts(id: String, spaceId: Int) =
        launchComponentAccount(id, spaceId, login = false)

    private fun launchComponentAccount(id: String, spaceId: Int, login: Boolean) = runBusy {
        val active = activeComponents[id] ?: withContext(Dispatchers.IO) {
            componentStore.activeComponent(id)
        }
        val packageName = ComponentAccounts.packageName(id, active?.manifest)
        if (active == null || packageName == null) {
            setNote(Tone.WARN, appContext.getString(R.string.component_download_first_note))
            publish()
            return@runBusy
        }
        if (!engine.spaceExists(spaceId)) {
            setNote(Tone.ERR, appContext.getString(R.string.spaces_gone))
            publish()
            return@runBusy
        }
        if (engine.componentVersionName(packageName, spaceId) == null &&
            isComponentEnabled(id)
        ) {
            installComponentIntoSpace(active, spaceId)
        }
        if (engine.componentVersionName(packageName, spaceId) == null) {
            setNote(
                Tone.WARN,
                appContext.getString(
                    R.string.component_space_not_installed_note,
                    active.manifest.name,
                    spaceName(spaceId),
                ),
            )
            publish()
            return@runBusy
        }
        // The container shares one pool of proxy process slots, so the
        // account screen runs alone like a game does.
        val guests = (GameCatalog.games.map { it.packageName } +
            (activeComponents.values + active).flatMap { component ->
                component.manifest.apks.map { it.packageName }
            }).distinct()
        engine.stopOtherGuests(guests, packageName, spaceId)
        val opened = try {
            engine.startComponentActivity(
                packageName,
                if (login) ComponentAccounts.LOGIN_ACTIVITY else ComponentAccounts.ACCOUNTS_ACTIVITY,
                if (login) null else ComponentAccounts.ACCOUNTS_URI,
                spaceId,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            false
        }
        val name = spaceName(spaceId)
        if (opened) {
            setNote(
                Tone.OK,
                appContext.getString(
                    if (login) R.string.component_login_opened else R.string.component_accounts_opened,
                    name,
                ),
            )
        } else {
            setNote(
                Tone.ERR,
                appContext.getString(
                    if (login) R.string.component_login_failed else R.string.component_accounts_failed,
                    name,
                ),
            )
        }
        publish()
    }

    private fun installMod() = runBusy {
        val currentMode = mode as? Mode.Game ?: return@runBusy
        val info = GameCatalog.byId(currentMode.gameId) ?: return@runBusy
        val current = installedMods[info.modId]
        var entry = packageIndex[info.modId]
        if (entry == null || (current != null && entry.versionCode <= current.versionCode)) {
            val fresh = loadFreshIndex()
            if (fresh != null) {
                entry = fresh.mods[info.modId] ?: entry
            }
        }
        if (entry == null) {
            setNote(Tone.WARN, appContext.getString(R.string.mod_unavailable))
            publish()
            return@runBusy
        }
        if (entry.minKiboxVersion > hostVersionCode()) {
            setNote(Tone.WARN, appContext.getString(R.string.mod_needs_host))
            publish()
            return@runBusy
        }
        val modId = info.modId
        liveModStates[modId] = PackageState.Downloading(Phase.DOWNLOADING, 0L, entry.size)
        publish()
        try {
            packageManager.install(
                entry,
                onState = { state ->
                    withContext(Dispatchers.Main.immediate) {
                        liveModStates[modId] = state
                        publish()
                    }
                },
                refreshInfo = { loadFreshIndex()?.mods?.get(modId) },
            )
            liveModStates.remove(modId)
            installedMods = withContext(Dispatchers.IO) { readInstalledMods() }
            setNote(Tone.OK, appContext.getString(R.string.mod_installed_note, info.displayName))
        } catch (e: CancellationException) {
            liveModStates.remove(modId)
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Mod install failed for $modId", t)
            liveModStates[modId] = PackageState.Failed(
                t.message ?: appContext.getString(R.string.mod_install_failed),
                true,
            )
        }
        publish()
    }

    private data class FreshIndex(
        val mods: Map<String, ModPackageInfo>,
        val components: Map<String, ComponentPackageInfo>,
    )

    /** Fetches and caches the index; returns null when offline or invalid. */
    private suspend fun loadFreshIndex(): FreshIndex? {
        val text = withContext(Dispatchers.IO) { fetchIndexText() } ?: return null
        val mods = parseIndex(text) ?: return null
        val components = parseComponentIndex(text) ?: return null
        packageIndex = mods
        componentIndex = components
        withContext(Dispatchers.IO) { indexStore.writeCachedText(text) }
        prefs.edit().putLong(PREF_INDEX_CHECK_MS, System.currentTimeMillis()).apply()
        return FreshIndex(mods, components)
    }

    private fun fetchIndexText(): String? = try {
        ModIndex.fetchText()
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    private fun parseIndex(text: String): Map<String, ModPackageInfo>? = try {
        ModIndex.parse(text)
    } catch (e: ModPackageException) {
        null
    }

    private fun parseComponentIndex(text: String): Map<String, ComponentPackageInfo>? = try {
        ComponentIndex.parse(text)
    } catch (e: ModPackageException) {
        null
    }

    private fun readInstalledMods(): Map<String, ModManifest> {
        val result = LinkedHashMap<String, ModManifest>()
        for (info in GameCatalog.games) {
            modStore.activePackage(info.modId)?.let { result[info.modId] = it.manifest }
        }
        return result
    }

    private fun toUiSettings(manifest: ModManifest, spaceId: Int): List<ModSettingValue> {
        val effective = modStore.effectiveSettings(manifest, spaceId)
        return manifest.settings.map { spec ->
            when (spec) {
                is ModSettingSpec.Toggle -> ModSettingValue(
                    key = spec.key,
                    label = spec.label,
                    value = SettingValue.Toggle(
                        on = effective[spec.key] == "1",
                        default = spec.default,
                    ),
                )
                is ModSettingSpec.Number -> ModSettingValue(
                    key = spec.key,
                    label = spec.label,
                    value = SettingValue.Number(
                        value = effective[spec.key]?.toIntOrNull() ?: spec.default,
                        default = spec.default,
                        min = spec.minimum,
                        max = spec.maximum,
                        step = spec.step,
                        unit = spec.unit,
                        options = spec.options,
                    ),
                )
            }
        }
    }

    private fun hostVersionCode(): Long = try {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    } catch (t: Throwable) {
        Log.w(TAG, "Host version lookup failed: $t")
        0L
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
        lastSpaces.firstOrNull { it.id == spaceId }?.name
            ?: gamePage?.spaces?.firstOrNull { it.id == spaceId }?.name
            ?: if (spaceId == DEFAULT_SPACE_ID) {
                "Default"
            } else {
                appContext.getString(R.string.space_numbered, spaceId)
            }

    private fun componentEnabledKey(componentId: String): String =
        "$PREF_COMPONENT_PREFIX${componentId}_enabled"

    private fun isComponentEnabled(componentId: String): Boolean {
        val key = componentEnabledKey(componentId)
        if (prefs.contains(key)) {
            return prefs.getBoolean(key, false)
        }
        val legacyPrefix = "$PREF_COMPONENT_PREFIX${componentId}_space_"
        val enabledInAnySpace = prefs.all.any { (name, value) ->
            name.startsWith(legacyPrefix) && value == true
        }
        prefs.edit().putBoolean(key, enabledInAnySpace).apply()
        return enabledInAnySpace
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
        const val PREF_COMPONENT_PREFIX = "component_"
        const val PREF_INDEX_CHECK_MS = "index_checked_at"
        const val INDEX_CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000
        const val INSTALL_ATTEMPTS = 6
        const val RETRY_DELAY_MS = 1000L
        const val LEGACY_MIRROR_PACKAGES_DIR = "/storage/emulated/0/Kibox/packages"
    }
}
