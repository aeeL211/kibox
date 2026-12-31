package aeeL.kibox.mods

import android.app.Application
import android.content.Context
import java.io.File

/** Entry point of a downloadable mod. Implementations live in the mod's dex. */
interface ModEntry {
    /** Starts the mod in the guest game process. Exceptions fail safe to vanilla. */
    fun start(ctx: ModContext)
}

/** Host-provided values a mod may read while starting inside a space. */
class ModContext(
    val hostContext: Context,
    val guestApplication: Application,
    val spaceId: Int,
    val modId: String,
    val versionCode: Long,
    val nativeLibraryPath: String,
    val assetsDir: File,
    val filesDir: File,
    val cacheDir: File,
    val settings: Map<String, String>,
    val settingsFile: File,
)
