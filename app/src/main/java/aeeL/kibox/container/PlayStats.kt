package aeeL.kibox.container

/** On-screen game time for one `(game, space)` pair, counted since tracking began. */
data class PlayStats(val totalMillis: Long, val sinceEpochMillis: Long)
