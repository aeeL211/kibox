package aeeL.kibox.game

/** One game supported by Kibox. Adding a game is a new entry in [GameCatalog]. */
data class GameInfo(
    /** Stable id used by UI state, play time records, and package indexes. */
    val id: String,
    /** Package name of the game as installed from the store. */
    val packageName: String,
    /** Shown on the launcher screens and in status messages. */
    val displayName: String,
    /** Id of the optional mod package built for this game. */
    val modId: String
)

/**
 * Every game Kibox can clone and run. The container itself is game-agnostic:
 * it only ever sees package names, so a new game needs a data entry here (and
 * a [aeeL.kibox.game.GameInfo] test row) rather than a new engine build.
 */
object GameCatalog {

    val games: List<GameInfo> = listOf(
        GameInfo(
            id = "boku",
            packageName = "com.pixticle.bokuboku",
            displayName = "Boku Boku",
            modId = "boku"
        ),
        GameInfo(
            id = "swl",
            packageName = "com.maxgames.stickwarlegacy",
            displayName = "Stick War: Legacy",
            modId = "swl"
        ),
        GameInfo(
            id = "bbr2",
            packageName = "com.vectorunit.cobalt.googleplay",
            displayName = "Beach Buggy Racing 2",
            modId = "bbr2"
        )
    )

    fun byId(id: String): GameInfo? = games.firstOrNull { it.id == id }

    fun byPackage(packageName: String): GameInfo? =
        games.firstOrNull { it.packageName == packageName }
}
