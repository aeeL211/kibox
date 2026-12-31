package aeeL.swl.ui

import aeeL.swl.R
import aeeL.swl.container.*
import aeeL.swl.game.Game
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Holds the controller and running job, so a rotation does not cancel a copy. */
class SpacesViewModel(app: Application) : AndroidViewModel(app) {

    enum class Tone { OK, WARN, ERR }

    /** [spaceId] fills the string's placeholder; null means the game's name. */
    data class Note(val tone: Tone, val text: Int, val spaceId: Int? = null)

    sealed interface Mode {
        data object Browse : Mode
        data object Settings : Mode
        data class PickTarget(val source: Int) : Mode
        data class ConfirmCopy(val source: Int, val target: Int) : Mode
        data class ConfirmDelete(val id: Int) : Mode
    }

    data class Ui(
        val mode: Mode = Mode.Browse,
        val busy: Boolean = false,
        val active: Int? = null,
        val note: Note? = null,
        val selected: Int = DEFAULT_SPACE_ID
    )

    val controller = BoxController(BlackBoxEngine(app, Game.current))
    private val scope = MainScope()
    private val prefs = app.getSharedPreferences("spaces", 0)
    private val _ui = MutableStateFlow(Ui(selected = prefs.getInt("selected", DEFAULT_SPACE_ID)))
    val ui = _ui.asStateFlow()
    private var job: Job? = null
    private val modStore = ModSettingsStore.forHost(app)
    private val _modSettings = MutableStateFlow(loadModSettings())
    val modSettings = _modSettings.asStateFlow()

    init {
        modStore.write(_modSettings.value)
        cleanupLegacyGmsOnce()
    }

    /** Stays null until the backend records play time (BACKEND_BRIEF_PLAYTIME.md). */
    val playStats: StateFlow<PlayStats?> = controller.playStats

    fun toggleMod(toggle: ModToggle) {
        setMod(toggle, !_modSettings.value[toggle])
    }

    fun cycleMod(number: ModNumber) {
        val current = _modSettings.value[number]
        val next = if (current >= number.maximum) number.minimum else current + number.step
        setMod(number, next)
    }

    /**
     * Older builds could leave Google Play Services clones in existing spaces.
     * Remove them once; failures stay unmarked and retry on the next launch.
     */
    private fun cleanupLegacyGmsOnce() {
        if (prefs.getBoolean(PREF_LEGACY_GMS_CLEANED, false)) return
        scope.launch {
            if (controller.cleanupLegacyGms()) {
                prefs.edit().putBoolean(PREF_LEGACY_GMS_CLEANED, true).apply()
            }
        }
    }

    private fun setMod(toggle: ModToggle, enabled: Boolean) {
        val next = _modSettings.value.with(toggle, enabled)
        prefs.edit().putBoolean(PREF_MOD + toggle.key, enabled).apply()
        _modSettings.value = next
        modStore.write(next)
    }

    private fun setMod(number: ModNumber, value: Int) {
        val clamped = number.clamp(value)
        val next = _modSettings.value.with(number, clamped)
        prefs.edit().putInt(PREF_MOD + number.key, clamped).apply()
        _modSettings.value = next
        modStore.write(next)
    }

    private fun loadModSettings(): ModSettings {
        var settings = ModToggle.entries.fold(ModSettings()) { current, toggle ->
            current.with(
                toggle, prefs.getBoolean(PREF_MOD + toggle.key, toggle.default)
            )
        }
        settings = ModNumber.entries.fold(settings) { current, number ->
            current.with(
                number, prefs.getInt(PREF_MOD + number.key, number.default)
            )
        }
        return settings
    }

    fun show(mode: Mode) = _ui.update { it.copy(mode = mode) }

    fun select(id: Int) {
        prefs.edit().putInt("selected", id).apply()
        _ui.update { it.copy(selected = id, note = null) }
    }

    fun refresh() {
        scope.launch { controller.refreshSpaces() }
        scope.launch { controller.refreshPlayStats() }
    }

    fun play(id: Int) = exclusive {
        _ui.update { it.copy(active = null) }
        controller.start(id)
        when (val state = controller.state.value) {
            BoxState.Running -> {
                _ui.update { it.copy(active = id) }
                note(Tone.OK, R.string.spaces_running, id)
            }
            BoxState.GameMissing -> note(Tone.WARN, R.string.box_missing)
            is BoxState.Failed -> when (state.step) {
                BoxState.Step.SPACE -> gone()
                BoxState.Step.PREPARE -> note(Tone.ERR, R.string.box_prepare_failed)
                BoxState.Step.LAUNCH -> note(Tone.ERR, R.string.box_launch_failed)
            }
            BoxState.Idle, BoxState.Preparing -> Unit
        }
    }

    fun create() = exclusive {
        when (val result = controller.createSpace()) {
            is CreateSpaceResult.Created -> {
                select(result.space.id)
                note(Tone.OK, R.string.spaces_created, result.space.id)
            }
            is CreateSpaceResult.Failed -> note(Tone.ERR, R.string.spaces_create_failed)
        }
    }

    fun delete(id: Int) = exclusive {
        when (val result = controller.deleteSpace(id)) {
            DeleteSpaceResult.Deleted -> {
                _ui.update { it.copy(active = it.active.takeIf { a -> a != id }) }
                if (_ui.value.selected == id) select(DEFAULT_SPACE_ID)
                note(Tone.OK, R.string.spaces_deleted, id)
            }
            is DeleteSpaceResult.Failed ->
                if (result.error == SpaceError.SPACE_NOT_FOUND) gone()
                else note(Tone.ERR, R.string.spaces_delete_failed, id)
        }
    }

    fun copy(source: Int, target: Int) = exclusive {
        // The copy stops the target's game.
        _ui.update { it.copy(active = it.active.takeIf { a -> a != target }) }
        val result = try {
            controller.copySpaceData(source, target)
        } catch (e: CancellationException) {
            note(Tone.WARN, R.string.spaces_copy_cancelled, target)
            throw e
        }
        when (result) {
            is CopyResult.Success -> note(Tone.OK, R.string.spaces_copied, target)
            is CopyResult.Failed -> {
                Log.e("Launcher", "Copy failed: ${result.error} ${result.message}")
                if (result.error == CopyError.SPACE_NOT_FOUND) gone()
                else note(Tone.ERR, R.string.spaces_copy_failed, target)
            }
        }
    }

    fun cancelCopy() {
        job?.cancel()
    }

    override fun onCleared() = scope.cancel()

    /** One operation at a time; the screen disables its actions while busy. */
    private fun exclusive(block: suspend () -> Unit) {
        if (_ui.value.busy) return
        _ui.update { it.copy(mode = Mode.Browse, busy = true, note = null) }
        job = scope.launch {
            try {
                block()
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    private fun note(tone: Tone, text: Int, spaceId: Int? = null) =
        _ui.update { it.copy(note = Note(tone, text, spaceId)) }

    private suspend fun gone() {
        note(Tone.ERR, R.string.spaces_gone)
        controller.refreshSpaces()
    }

    companion object {
        private const val PREF_MOD = "mod_"
        private const val PREF_LEGACY_GMS_CLEANED = "legacy_gms_cleaned"
    }
}
