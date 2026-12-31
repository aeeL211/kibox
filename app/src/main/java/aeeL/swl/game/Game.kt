package aeeL.swl.game

/**
 * The guest this build runs. Supporting another game means writing a
 * [GuestGame] and pointing [current] at it; nothing else in the app changes.
 */
object Game {
    val current: GuestGame = StickWarLegacy
}
