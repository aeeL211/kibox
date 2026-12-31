package aeeL.kibox.container

/** The default space id, whose data keeps the legacy single-space layout. */
const val DEFAULT_SPACE_ID = 0

/**
 * One isolated player profile, backed by a BlackBox user id. Spaces are shared
 * by every game in the catalog; whether a game is cloned into a space is a
 * `(game, space)` property tracked separately.
 */
data class SpaceInfo(
    val id: Int,
    val name: String,
    val isDefault: Boolean
)

/** Errors that can be reported by space listing, creation, or deletion. */
enum class SpaceError {
    DEFAULT_SPACE_PROTECTED,
    SPACE_NOT_FOUND,
    CREATE_FAILED,
    DELETE_FAILED,
    LOAD_FAILED
}

/** Observable state of the space list. */
sealed interface SpaceListState {
    data object Loading : SpaceListState
    data class Ready(val spaces: List<SpaceInfo>) : SpaceListState
    data class Failed(val error: SpaceError) : SpaceListState
}

sealed interface CreateSpaceResult {
    data class Created(val space: SpaceInfo) : CreateSpaceResult
    data class Failed(val error: SpaceError) : CreateSpaceResult
}

sealed interface DeleteSpaceResult {
    data object Deleted : DeleteSpaceResult
    data class Failed(val error: SpaceError) : DeleteSpaceResult
}

/**
 * Picks the space to show for a game: the remembered [preferred] space while
 * it still exists, otherwise the default space 0. A list that lacks the
 * default space (unexpected for a healthy session) falls back to its first
 * entry rather than pointing at a space that is not there.
 */
fun resolveSelectedSpaceId(preferred: Int?, spaces: List<SpaceInfo>): Int {
    if (preferred != null && spaces.any { it.id == preferred }) {
        return preferred
    }
    if (spaces.any { it.id == DEFAULT_SPACE_ID }) {
        return DEFAULT_SPACE_ID
    }
    return spaces.firstOrNull()?.id ?: DEFAULT_SPACE_ID
}
