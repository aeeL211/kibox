package aeeL.mods.domain

/**
 * Room member parsed from the text prepared by the game thread:
 * `name<TAB>key<TAB>role<TAB>watch`.
 */
data class Player(val key: String, val name: String, val role: PlayerRole, val watch: Int) {
    val skinCopied: Boolean
        get() = watch and WATCH_SKIN != 0

    val portraitCopied: Boolean
        get() = watch and WATCH_PORTRAIT != 0

    companion object {
        const val WATCH_SKIN = 1
        const val WATCH_PORTRAIT = 2
    }
}

enum class PlayerRole(val label: String) {
    HOST("host"),
    SELF("kamu"),
    GUEST("tamu");

    companion object {
        fun fromLabel(label: String): PlayerRole =
            entries.firstOrNull { it.label == label } ?: GUEST
    }
}

object PlayerListParser {

    /** Later duplicate keys win, so the newest row for a player is used. */
    fun parse(data: String): List<Player> {
        val players = LinkedHashMap<String, Player>()
        for (line in data.split("\n")) {
            val fields = line.split("\t", limit = 4)
            if (fields.size < 3 || fields[0].isEmpty() || fields[1].isEmpty()) {
                continue
            }
            val watch = fields.getOrNull(3)?.toIntOrNull() ?: 0
            players[fields[1]] = Player(
                key = fields[1],
                name = fields[0],
                role = PlayerRole.fromLabel(fields[2]),
                watch = watch
            )
        }
        return players.values.toList()
    }
}

/** Local player position: `tileX<TAB>tileY<TAB>worldX<TAB>worldY`. */
data class PlayerPosition(val x: String, val y: String) {
    companion object {
        fun parse(data: String?): PlayerPosition? {
            if (data.isNullOrEmpty()) {
                return null
            }
            val fields = data.split("\t", limit = 4)
            if (fields.size < 2 || fields[0].isEmpty() || fields[1].isEmpty()) {
                return null
            }
            return PlayerPosition(fields[0], fields[1])
        }
    }
}
