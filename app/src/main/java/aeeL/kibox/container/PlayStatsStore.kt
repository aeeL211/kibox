package aeeL.kibox.container

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * One launcher-owned play time record for a `(game, space)` pair. The host
 * process reads [file] under its internal files directory; guest processes
 * write the same file because they run under the launcher UID. Every game and
 * space has its own file so totals never leak between them. Writes go through
 * a temp file so a reader never sees a partial record.
 */
class PlayStatsStore(private val file: File) {

    fun read(): PlayStats? = try {
        if (!file.isFile) {
            null
        } else {
            val parts = file.readText(Charsets.UTF_8).trim().split(WHITESPACE)
            val total = parts.getOrNull(0)?.toLongOrNull()
            val since = parts.getOrNull(1)?.toLongOrNull()
            if (parts.size == 2 && total != null && since != null &&
                total >= 0L && since > 0L
            ) {
                PlayStats(total, since)
            } else {
                null
            }
        }
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    fun write(stats: PlayStats) {
        val content = "${stats.totalMillis} ${stats.sinceEpochMillis}\n"
        try {
            val directory = file.parentFile
            if (directory != null && !directory.isDirectory && !directory.mkdirs()) {
                return
            }
            val temp = File(directory, file.name + ".tmp")
            temp.writeText(content, Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.writeText(content, Charsets.UTF_8)
                temp.delete()
            }
        } catch (e: IOException) {
            // Play time is best effort; a failed write is retried on the next checkpoint.
        } catch (e: SecurityException) {
        }
    }

    companion object {
        private val WHITESPACE = Regex("\\s+")
        private const val DIRECTORY = "playtime"

        /**
         * Launcher internal storage, outside every space's data tree:
         * `files/playtime/<gameId>/<spaceId>.txt`.
         */
        fun forGameSpace(
            context: Context,
            gameId: String,
            spaceId: Int
        ): PlayStatsStore = forGameSpace(context.filesDir, gameId, spaceId)

        /** Same layout as [forGameSpace] rooted at an explicit files directory. */
        internal fun forGameSpace(
            filesDir: File,
            gameId: String,
            spaceId: Int
        ): PlayStatsStore {
            val gameDirectory = File(File(filesDir, DIRECTORY), gameId)
            return PlayStatsStore(File(gameDirectory, "$spaceId.txt"))
        }
    }
}
