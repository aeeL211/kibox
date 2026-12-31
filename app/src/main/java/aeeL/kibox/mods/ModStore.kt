package aeeL.kibox.mods

import android.content.Context
import java.io.File
import java.io.IOException

/** One validated installed mod version extracted under the host files dir. */
data class InstalledMod(
    val manifest: ModManifest,
    val directory: File,
)

/**
 * Host-owned storage for installed mod packages, per-space state, and mod
 * runtime directories. Everything lives under the launcher's files and cache
 * dirs, outside every space data tree, so space copy or delete never touches
 * mod state.
 */
class ModStore(filesDir: File, cacheDir: File) {
    private val packagesDir = File(filesDir, "mods")
    private val stateDir = File(filesDir, "mod_state")
    private val runtimeDir = File(filesDir, "mod_runtime")
    private val cacheRoot = File(cacheDir, "mod_runtime")

    constructor(context: Context) : this(context.filesDir, context.cacheDir)

    /**
     * Returns the newest valid installed version for [modId], skipping
     * incomplete or corrupt version directories instead of crashing.
     */
    fun activePackage(modId: String): InstalledMod? {
        val versionDirs = File(packagesDir, modId).listFiles()
            ?.filter { dir ->
                val version = dir.name.toLongOrNull()
                dir.isDirectory && version != null && version > 0
            }
            ?.sortedByDescending { it.name.toLong() }
            ?: return null
        for (directory in versionDirs) {
            val manifestFile = File(directory, "mod.json")
            if (!manifestFile.isFile) {
                continue
            }
            val manifest = try {
                ModManifestParser.parse(manifestFile.readText(Charsets.UTF_8))
            } catch (e: ModPackageException) {
                continue
            } catch (e: IOException) {
                continue
            } catch (e: SecurityException) {
                continue
            }
            val directoryVersion = directory.name.toLong()
            if (manifest.id == modId && manifest.versionCode == directoryVersion) {
                return InstalledMod(manifest, directory)
            }
        }
        return null
    }

    fun isEnabled(modId: String, spaceId: Int): Boolean =
        readText(enabledFile(modId, spaceId))?.trim() == "1"

    fun setEnabled(modId: String, spaceId: Int, enabled: Boolean) {
        writeAtomically(enabledFile(modId, spaceId), if (enabled) "1\n" else "0\n")
    }

    /**
     * Resolves stored values against the manifest schema. Missing, malformed,
     * off-step, or out-of-range values fall back to the manifest default.
     */
    fun effectiveSettings(manifest: ModManifest, spaceId: Int): Map<String, String> {
        val stored = readStoredSettings(manifest.id, spaceId)
        val result = LinkedHashMap<String, String>()
        for (spec in manifest.settings) {
            val raw = stored[spec.key]
            result[spec.key] = when (spec) {
                is ModSettingSpec.Toggle -> when (raw) {
                    "1" -> "1"
                    "0" -> "0"
                    else -> if (spec.default) "1" else "0"
                }
                is ModSettingSpec.Number -> {
                    val value = raw?.toIntOrNull()?.takeIf {
                        it in spec.minimum..spec.maximum &&
                            (it.toLong() - spec.minimum.toLong()) % spec.step.toLong() == 0L
                    } ?: spec.default
                    value.toString()
                }
            }
        }
        return result
    }

    /** Stores one scheme value atomically; manifest validation clamps it on read. */
    fun setSetting(modId: String, spaceId: Int, key: String, value: String) {
        val values = readStoredSettings(modId, spaceId).toMutableMap()
        values[key] = value
        val content = values.entries.joinToString(separator = "\n", postfix = "\n") {
            "${it.key}=${it.value}"
        }
        writeAtomically(settingsFile(modId, spaceId), content)
    }

    /** Writes the flat `key=value` settings file handed to the mod at launch. */
    fun writeRuntimeSettings(
        modId: String,
        spaceId: Int,
        settings: Map<String, String>,
    ): File {
        val file = File(File(runtimeDir, modId), "$spaceId/mod_settings.txt")
        val postfix = if (settings.isEmpty()) "" else "\n"
        val text = settings.entries.joinToString(separator = "\n", postfix = postfix) {
            "${it.key}=${it.value}"
        }
        writeAtomically(file, text)
        return file
    }

    fun runtimeFilesDir(modId: String, spaceId: Int): File =
        File(File(runtimeDir, modId), "$spaceId/files")

    fun runtimeCacheDir(modId: String, spaceId: Int): File =
        File(File(cacheRoot, modId), spaceId.toString())

    private fun enabledFile(modId: String, spaceId: Int): File =
        File(File(stateDir, modId), "$spaceId.enabled")

    private fun settingsFile(modId: String, spaceId: Int): File =
        File(File(stateDir, modId), "$spaceId.settings")

    private fun readStoredSettings(modId: String, spaceId: Int): Map<String, String> {
        val text = readText(settingsFile(modId, spaceId)) ?: return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue
            }
            val split = trimmed.indexOf('=')
            if (split <= 0) {
                continue
            }
            val key = trimmed.substring(0, split).trim()
            val value = trimmed.substring(split + 1).trim()
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    private fun readText(file: File): String? = try {
        if (file.isFile) file.readText(Charsets.UTF_8) else null
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    private fun writeAtomically(file: File, content: String): Boolean = try {
        val directory = file.parentFile
        if (directory != null && !directory.isDirectory && !directory.mkdirs()) {
            false
        } else {
            val temp = File(directory, file.name + ".tmp")
            temp.writeText(content, Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.writeText(content, Charsets.UTF_8)
                temp.delete()
            }
            true
        }
    } catch (e: IOException) {
        false
    } catch (e: SecurityException) {
        false
    }
}
