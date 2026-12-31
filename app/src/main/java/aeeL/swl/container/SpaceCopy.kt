package aeeL.swl.container

/** The part of the game copy currently being transferred. */
enum class CopyPhase {
    PREPARING,
    INTERNAL,
    EXTERNAL
}

/**
 * Cumulative copy progress. Byte and file totals cover the whole job and are
 * known once scanning finishes; during [CopyPhase.PREPARING] they can be 0.
 */
data class CopyProgress(
    val phase: CopyPhase,
    val copiedBytes: Long,
    val totalBytes: Long,
    val copiedFiles: Int,
    val totalFiles: Int
)

enum class CopyError {
    SAME_SPACE,
    SPACE_NOT_FOUND,
    IO_ERROR
}

sealed interface CopyResult {
    data class Success(
        val sourceId: Int,
        val targetId: Int,
        val copiedBytes: Long,
        val copiedFiles: Int,
        val durationMillis: Long
    ) : CopyResult

    data class Failed(
        val sourceId: Int,
        val targetId: Int,
        val error: CopyError,
        val message: String? = null
    ) : CopyResult
}

/** Live state of the latest copy job, exposed by [BoxController.copyState]. */
sealed interface CopyState {
    data object Idle : CopyState

    data class Running(
        val sourceId: Int,
        val targetId: Int,
        val progress: CopyProgress
    ) : CopyState

    data class Succeeded(val result: CopyResult.Success) : CopyState

    data class Failed(
        val sourceId: Int,
        val targetId: Int,
        val error: CopyError,
        val message: String? = null
    ) : CopyState
}
