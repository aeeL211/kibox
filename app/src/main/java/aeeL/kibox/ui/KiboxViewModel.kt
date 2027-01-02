package aeeL.kibox.ui

import aeeL.kibox.R
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The backend: the contract's actions plus the state they produce. */
interface KiboxBackend : KiboxActions {
    val state: StateFlow<KiboxUiState>
}

/** Implemented by the Application class. The backend must be a process-wide instance. */
interface KiboxHost {
    val kiboxBackend: KiboxBackend
}

class KiboxViewModel(app: Application) : AndroidViewModel(app) {

    private val backend: KiboxBackend = (app as? KiboxHost)?.kiboxBackend
        ?: UnwiredBackend(app.getString(R.string.backend_missing))

    val state: StateFlow<KiboxUiState> get() = backend.state
    val actions: KiboxActions get() = backend

    /** The note instance the user closed. A newly created Note shows again. */
    var dismissedNote: Note? = null
}

/** Says so on screen instead of failing silently when nothing is wired up. */
private class UnwiredBackend(message: String) : KiboxBackend {
    override val state = MutableStateFlow(KiboxUiState(note = Note(Tone.ERR, message)))
    override fun refresh() = Unit
    override fun checkUpdates() = Unit
    override fun openGame(gameId: String) = Unit
    override fun openComponents() = Unit
    override fun back() = Unit
    override fun selectSpace(spaceId: Int) = Unit
    override fun play(spaceId: Int) = Unit
    override fun createSpace() = Unit
    override fun deleteSpace(spaceId: Int) = Unit
    override fun copySpaceData(sourceId: Int, targetId: Int) = Unit
    override fun exportSpaceData(gameId: String, spaceId: Int, uri: android.net.Uri) = Unit
    override fun importSpaceData(gameId: String, spaceId: Int, uri: android.net.Uri) = Unit
    override fun downloadMod() = Unit
    override fun updateMod() = Unit
    override fun removeMod() = Unit
    override fun setModEnabled(enabled: Boolean) = Unit
    override fun setModSetting(key: String, value: SettingValue) = Unit
    override fun downloadComponent(id: String) = Unit
    override fun updateComponent(id: String) = Unit
    override fun setComponentEnabled(id: String, enabled: Boolean) = Unit
    override fun loginComponent(id: String, spaceId: Int) = Unit
    override fun openComponentAccounts(id: String, spaceId: Int) = Unit
}
