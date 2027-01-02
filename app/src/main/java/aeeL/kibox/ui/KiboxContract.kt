package aeeL.kibox.ui

import android.net.Uri

// Verbatim copy of contract/data-model.md. Delete this file if the backend already declares these types.

data class KiboxUiState(
    val mode: Mode = Mode.Home,
    val busy: Boolean = false,
    val note: Note? = null,
    val games: List<GameCard> = emptyList(),
    val game: GamePage? = null,          // non-null while mode is Mode.Game
    val components: List<ComponentCard> = emptyList(),
    val updateCheckRunning: Boolean = false
)

sealed interface Mode {
    data object Home : Mode
    data class Game(val gameId: String) : Mode
    data object Components : Mode
}

data class Note(val tone: Tone, val text: String)

enum class Tone { OK, WARN, ERR }

data class GameCard(
    val id: String,                      // "boku", "swl", ...
    val displayName: String,
    val packageName: String,
    val deviceInstalled: Boolean,        // game installed on the device
    val mod: PackageState,
    val modVersionName: String? = null,
    val modLatestVersionName: String? = null,
    val updateAvailable: Boolean = false
)

data class GamePage(
    val game: GameCard,
    val spaces: List<SpaceCard>,
    val selectedSpaceId: Int,
    val playStats: PlayStats?,           // selected space play time, null if unknown
    val modSettings: List<ModSettingValue> = emptyList(), // selected space
    val modEnabled: Boolean = false      // selected space
)

data class SpaceCard(
    val id: Int,
    val name: String,
    val isDefault: Boolean,
    val cloneInstalled: Boolean,
    val cloneNeedsUpdate: Boolean,
    val running: Boolean,
    val modEnabled: Boolean
)

data class PlayStats(val totalMillis: Long, val sinceEpochMillis: Long)

sealed interface PackageState {
    data object NotInstalled : PackageState
    data object Idle : PackageState     // installed / up to date
    data class Downloading(
        val phase: Phase = Phase.DOWNLOADING,
        val bytesRead: Long = 0L,
        val totalBytes: Long? = null
    ) : PackageState
    data class Installing(val label: String = "") : PackageState
    data class Failed(val message: String, val retryable: Boolean = true) : PackageState
}

enum class Phase { DOWNLOADING, VERIFYING, EXTRACTING, INSTALLING }

data class ModSettingValue(
    val key: String,
    val label: String,
    val description: String? = null,
    val value: SettingValue
)

sealed interface SettingValue {
    data class Toggle(val on: Boolean, val default: Boolean) : SettingValue
    data class Number(
        val value: Int,
        val default: Int,
        val min: Int,
        val max: Int,
        val step: Int,
        val unit: String? = null,
        val options: List<String> = emptyList() // if non-empty, render as choices (e.g. Mode A / Mode B)
    ) : SettingValue
}

data class ComponentCard(
    val id: String,                      // "gms"
    val name: String,                    // "microG (Play Games)"
    val description: String,
    val state: PackageState,
    val versionName: String? = null,
    val latestVersionName: String? = null,
    val updateAvailable: Boolean = false,
    val spaces: List<ComponentSpace>,
    val notes: List<String> = emptyList(), // caveats/warnings shown to user
    val authSupported: Boolean = false,  // offers Google login and account screens per space
    val enabled: Boolean = false         // active in every space
)

data class ComponentSpace(
    val spaceId: Int,
    val spaceName: String,
    val installed: Boolean,
    val installedVersionName: String? = null
)

interface KiboxActions {
    fun refresh()
    fun checkUpdates()

    fun openGame(gameId: String)
    fun openComponents()
    fun back()

    fun selectSpace(spaceId: Int)
    fun play(spaceId: Int)
    fun createSpace()
    fun deleteSpace(spaceId: Int)
    fun copySpaceData(sourceId: Int, targetId: Int)
    fun exportSpaceData(gameId: String, spaceId: Int, uri: Uri)
    fun importSpaceData(gameId: String, spaceId: Int, uri: Uri)

    // Mod of the currently open game (applies to the selected space where relevant)
    fun downloadMod()
    fun updateMod()
    fun removeMod()
    fun setModEnabled(enabled: Boolean)
    fun setModSetting(key: String, value: SettingValue)

    // Components page
    fun downloadComponent(id: String)
    fun updateComponent(id: String)
    fun setComponentEnabled(id: String, enabled: Boolean)
    fun loginComponent(id: String, spaceId: Int)
    fun openComponentAccounts(id: String, spaceId: Int)
}
