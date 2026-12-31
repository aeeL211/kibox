package aeeL.kibox.ui

/* Pure helpers with no Android dependency, so they are unit testable. */

val PackageState.working: Boolean
    get() = this is PackageState.Downloading || this is PackageState.Installing

/** Days, hours and minutes of a play time. */
fun playParts(totalMillis: Long): Triple<Long, Long, Long> {
    val minutes = (totalMillis / 60_000).coerceAtLeast(0)
    return Triple(minutes / 1440, minutes / 60 % 24, minutes % 60)
}

/** "Stick War: Legacy" becomes "SW". */
fun initials(name: String): String =
    name.split(' ', ':', '-').filter { it.isNotEmpty() }.take(2)
        .joinToString("") { it.take(1).uppercase() }

/** Turns a game id or setting key into a legal Android resource name. */
fun resourceName(prefix: String, key: String): String =
    prefix + key.lowercase().replace(Regex("[^a-z0-9_]"), "_")

/* Steps stay on the grid that starts at min, even when max is off it. */
fun stepDown(value: Int, min: Int, max: Int, step: Int): Int {
    val s = step.coerceAtLeast(1)
    return (min + Math.floorDiv(value - min - 1, s) * s).coerceIn(min, max)
}

fun stepUp(value: Int, min: Int, max: Int, step: Int): Int {
    val s = step.coerceAtLeast(1)
    return (min + (Math.floorDiv(value - min, s) + 1) * s).coerceIn(min, max)
}

/** The blocking loader is for short work only. Package progress stays on its page. */
fun blocksScreen(state: KiboxUiState): Boolean =
    state.busy &&
        state.games.none { it.mod.working } &&
        state.game?.game?.mod?.working != true &&
        state.components.none { it.state.working }
