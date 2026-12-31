package aeeL.swl.container

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Single launcher-owned record of play time. The host process reads [file]
 * under its internal files directory; guest processes write the same file
 * because they run under the launcher UID. Writes go through a temp file so a
 * reader never sees a partial record.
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
        private const val FILE_NAME = "play_stats.txt"

        /** Launcher internal storage, outside every space's data tree. */
        fun forHost(context: Context): PlayStatsStore =
            PlayStatsStore(File(context.filesDir, FILE_NAME))
    }
}
