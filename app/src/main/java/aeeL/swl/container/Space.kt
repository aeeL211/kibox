package aeeL.swl.container

/** The default space id, whose data keeps the legacy single-space layout. */
const val DEFAULT_SPACE_ID = 0

/** One isolated instance of the guest game, backed by a BlackBox user id. */
data class SpaceInfo(
    val id: Int,
    val name: String,
    val isDefault: Boolean,
    val gameInstalled: Boolean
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
