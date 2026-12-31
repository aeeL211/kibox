package aeeL.swl.container

/**
 * Everything the launcher screen needs to draw, and nothing else. The
 * controller owns this value; the UI turns it into text and actions.
 */
sealed interface BoxState {

    data object Idle : BoxState

    data object GameMissing : BoxState

    /** Cloning or updating the guest, then starting it. */
    data object Preparing : BoxState

    data object Running : BoxState

    data class Failed(val step: Step) : BoxState

    enum class Step { SPACE, PREPARE, LAUNCH }
}
