package aeeL.swl.container

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Launcher-owned file with the mod switches for the game process. The guest
 * reads it under the launcher UID; writes go through a temp file so the native
 * poller never sees a partial record.
 */
class ModSettingsStore(private val file: File) {

    fun read(): ModSettings = try {
        if (file.isFile) ModSettings.decode(file.readText(Charsets.UTF_8)) else ModSettings()
    } catch (e: IOException) {
        ModSettings()
    } catch (e: SecurityException) {
        ModSettings()
    }

    fun write(settings: ModSettings) {
        val content = settings.encode()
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
            // Settings stay in SharedPreferences; the next toggle retries the file.
        } catch (e: SecurityException) {
        }
    }

    companion object {
        private const val FILE_NAME = "mod_settings.txt"

        /** Launcher internal storage, outside every space's data tree. */
        fun forHost(context: Context): ModSettingsStore =
            ModSettingsStore(File(context.filesDir, FILE_NAME))
    }
}
