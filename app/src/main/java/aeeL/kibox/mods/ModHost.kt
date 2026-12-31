package aeeL.kibox.mods

import aeeL.kibox.game.GameInfo
import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import dalvik.system.DexClassLoader
import java.io.File

/**
 * Starts the active mod for one game inside its guest process when the mod is
 * enabled for that space. Every failure is logged and swallowed so the game
 * keeps running vanilla; a mod never crashes or blocks startup.
 */
object ModHost {
    private const val TAG = "ModHost"
    private const val SETTINGS_PROPERTY = "kibox.mod.settings"

    fun startForGame(host: Context, guest: Application, game: GameInfo, spaceId: Int) {
        try {
            val store = ModStore(host)
            if (!store.isEnabled(game.modId, spaceId)) {
                return
            }
            val installed = store.activePackage(game.modId)
            if (installed == null) {
                Log.w(TAG, "Mod ${game.modId} is enabled in space $spaceId but not installed")
                return
            }
            val manifest = installed.manifest
            if (manifest.id != game.modId || manifest.game != game.packageName) {
                Log.w(TAG, "Mod ${manifest.id} does not match game ${game.id}")
                return
            }
            if (manifest.minKiboxVersion > hostVersionCode(host)) {
                Log.w(TAG, "Mod ${manifest.id} requires a newer host")
                return
            }
            for ((path, expectedSha256) in manifest.files) {
                if (!ModFiles.verify(File(installed.directory, path), expectedSha256)) {
                    Log.e(TAG, "File $path failed verification for ${manifest.id}")
                    return
                }
            }
            val nativeFile = File(installed.directory, manifest.native)
            val dexFile = manifest.dex?.let { File(installed.directory, it) }
            val settings = store.effectiveSettings(manifest, spaceId)
            val settingsFile = store.writeRuntimeSettings(manifest.id, spaceId, settings)
            val filesDir = store.runtimeFilesDir(manifest.id, spaceId)
            val cacheDir = store.runtimeCacheDir(manifest.id, spaceId)
            if (!filesDir.isDirectory) {
                filesDir.mkdirs()
            }
            if (!cacheDir.isDirectory) {
                cacheDir.mkdirs()
            }
            val modContext = ModContext(
                hostContext = host,
                guestApplication = guest,
                spaceId = spaceId,
                modId = manifest.id,
                versionCode = manifest.versionCode,
                nativeLibraryPath = nativeFile.absolutePath,
                assetsDir = File(installed.directory, "assets"),
                filesDir = filesDir,
                cacheDir = cacheDir,
                settings = settings,
                settingsFile = settingsFile,
            )
            val entryClass = manifest.entry
            if (dexFile != null && entryClass != null) {
                val loader = DexClassLoader(
                    dexFile.absolutePath,
                    cacheDir.absolutePath,
                    null,
                    ModEntry::class.java.classLoader,
                )
                val type = Class.forName(entryClass, true, loader)
                if (!ModEntry::class.java.isAssignableFrom(type)) {
                    Log.e(TAG, "Entry $entryClass does not implement ModEntry")
                    return
                }
                val entry = type.getDeclaredConstructor().newInstance() as ModEntry
                entry.start(modContext)
            } else {
                System.setProperty(SETTINGS_PROPERTY, settingsFile.absolutePath)
                try {
                    System.load(nativeFile.absolutePath)
                } finally {
                    System.clearProperty(SETTINGS_PROPERTY)
                }
            }
            Log.i(TAG, "Started mod ${manifest.id} ${manifest.versionName} in space $spaceId")
        } catch (t: Throwable) {
            Log.e(TAG, "Mod start failed for ${game.id}: $t", t)
        }
    }

    private fun hostVersionCode(context: Context): Long = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    } catch (t: Throwable) {
        Log.w(TAG, "Host version lookup failed: $t")
        0L
    }
}
