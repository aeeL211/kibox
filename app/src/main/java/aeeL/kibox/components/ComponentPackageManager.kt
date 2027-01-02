package aeeL.kibox.components

import aeeL.kibox.mods.ModFiles
import aeeL.kibox.mods.ModPackageException
import aeeL.kibox.mods.pruneOldArchives
import aeeL.kibox.ui.PackageState
import aeeL.kibox.ui.Phase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

/**
 * Downloads, verifies, caches and extracts `.kzip` component packages. The
 * `.kzip` archive cache survives host reinstalls; extracted files live under
 * `filesDir/components/<id>/<versionCode>/`.
 */
class ComponentPackageManager(
    private val filesDir: File,
    private val packagesDir: File = File(filesDir, "packages"),
    private val mirrorPackagesDir: File? = null,
) {
    private val store = ComponentStore(filesDir)

    /** A manually copied `<id>-<versionCode>.kzip` archive newer than the active version. */
    data class LocalUpdate(val archive: File, val versionCode: Long)

    /**
     * Finds the newest manually copied component archive in the external
     * packages directory that is newer than [activeVersion].
     */
    fun findLocalUpdate(id: String, activeVersion: Long): LocalUpdate? {
        val prefix = "$id-"
        val suffix = ".kzip"
        return packagesDir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.startsWith(prefix) && it.name.endsWith(suffix) }
            ?.mapNotNull { file ->
                val version = file.name
                    .substring(prefix.length, file.name.length - suffix.length)
                    .toLongOrNull() ?: return@mapNotNull null
                if (version > activeVersion) LocalUpdate(file, version) else null
            }
            ?.maxByOrNull { it.versionCode }
    }

    /** Reads and validates a manually copied update archive before activation. */
    fun localUpdateInfo(id: String, archive: File): ComponentPackageInfo {
        val prefix = "$id-"
        val suffix = ".kzip"
        if (!archive.isFile || !archive.name.startsWith(prefix) ||
            !archive.name.endsWith(suffix)
        ) {
            throw ModPackageException("Invalid manual component package")
        }
        val version = archive.name
            .substring(prefix.length, archive.name.length - suffix.length)
            .toLongOrNull() ?: throw ModPackageException("Invalid manual component package")
        val manifest = readManifest(archive)
        if (manifest.id != id || manifest.versionCode != version) {
            throw ModPackageException("Manifest does not match package filename")
        }
        return ComponentPackageInfo(
            id = manifest.id,
            name = manifest.name,
            description = "",
            versionCode = manifest.versionCode,
            versionName = manifest.versionName,
            url = "",
            size = archive.length(),
            sha256 = "",
            minKiboxVersion = manifest.minKiboxVersion,
        )
    }

    private fun readManifest(archive: File): ComponentManifest {
        ZipFile(archive).use { zip ->
            val entry = zip.getEntry(MANIFEST_NAME)
                ?: throw ModPackageException("Package is missing component.json")
            val text = zip.getInputStream(entry)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            return ComponentManifestParser.parse(text)
        }
    }

    /** Returns a cached archive matching the index size and sha256, if any. */
    fun findCached(info: ComponentPackageInfo): File? {
        val name = "${info.id}-${info.versionCode}.kzip"
        for (dir in listOfNotNull(packagesDir, mirrorPackagesDir)) {
            val candidate = File(dir, name)
            if (!candidate.isFile || candidate.length() != info.size) {
                continue
            }
            if (ModFiles.verify(candidate, info.sha256)) {
                return candidate
            }
        }
        return null
    }

    suspend fun install(
        info: ComponentPackageInfo,
        onState: suspend (PackageState) -> Unit,
    ) {
        val cached = findCached(info)
        val archive = if (cached != null) {
            cached
        } else {
            onState(PackageState.Downloading(Phase.DOWNLOADING, 0L, info.size))
            val temp = withContext(Dispatchers.IO) { downloadToTemp(info, onState) }
            onState(PackageState.Downloading(Phase.VERIFYING, info.size, info.size))
            withContext(Dispatchers.IO) { promoteCached(temp, info) }
        }
        onState(PackageState.Downloading(Phase.EXTRACTING, info.size, info.size))
        withContext(Dispatchers.IO) { extractAndActivate(info, archive) }
    }

    /** Extracts cached components that are missing from internal storage, offline. */
    suspend fun restoreCached(index: Map<String, ComponentPackageInfo>) {
        for ((id, info) in index) {
            val active = store.activeComponent(id)
            if (active != null) {
                pruneOldArchives(
                    listOfNotNull(packagesDir, mirrorPackagesDir),
                    id,
                    "kzip",
                    active.manifest.versionCode,
                    active.directory.lastModified(),
                )
                continue
            }
            val cached = findCached(info) ?: continue
            try {
                withContext(Dispatchers.IO) { extractAndActivate(info, cached) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // A corrupt or incomplete cache entry is ignored.
            }
        }
    }

    private suspend fun downloadToTemp(
        info: ComponentPackageInfo,
        onState: suspend (PackageState) -> Unit,
    ): File {
        if (!packagesDir.isDirectory && !packagesDir.mkdirs()) {
            throw IOException("Cannot create package cache directory")
        }
        val temp = File.createTempFile(".download-", ".tmp", packagesDir)
        try {
            val connection = (URL(info.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Kibox")
            }
            try {
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IOException("HTTP $code")
                }
                var readTotal = 0L
                var lastReported = -1L
                val buffer = ByteArray(16 * 1024)
                connection.inputStream.use { input ->
                    temp.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            readTotal += read
                            if (readTotal > info.size) {
                                throw IOException("Package is larger than expected")
                            }
                            output.write(buffer, 0, read)
                            if (readTotal - lastReported >= PROGRESS_STEP_BYTES ||
                                readTotal == info.size
                            ) {
                                lastReported = readTotal
                                onState(
                                    PackageState.Downloading(
                                        Phase.DOWNLOADING,
                                        readTotal,
                                        info.size,
                                    )
                                )
                            }
                        }
                    }
                }
                if (readTotal != info.size) {
                    throw IOException("Package size mismatch")
                }
                onState(PackageState.Downloading(Phase.VERIFYING, info.size, info.size))
                if (!ModFiles.verify(temp, info.sha256)) {
                    throw IOException("Package checksum mismatch")
                }
                return temp
            } finally {
                connection.disconnect()
            }
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    private fun promoteCached(temp: File, info: ComponentPackageInfo): File {
        val target = File(packagesDir, "${info.id}-${info.versionCode}.kzip")
        if (target.exists()) {
            target.delete()
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        mirrorCopy(target)
        return target
    }

    private fun mirrorCopy(source: File) {
        val dir = mirrorPackagesDir ?: return
        try {
            if (!dir.isDirectory && !dir.mkdirs()) {
                return
            }
            source.copyTo(File(dir, source.name), overwrite = true)
        } catch (t: Throwable) {
            // The external mirror is optional; the internal cache is authoritative.
        }
    }

    /** Validates the extracted manifest and files, then activates the version atomically. */
    fun extractAndActivate(info: ComponentPackageInfo, archive: File) {
        val componentDir = File(filesDir, "components/${info.id}")
        if (!componentDir.isDirectory && !componentDir.mkdirs()) {
            throw IOException("Cannot create component directory")
        }
        val tempDir = File.createTempFile(".extract-", ".tmp", componentDir)
        if (!tempDir.delete() || !tempDir.mkdirs()) {
            throw IOException("Cannot create extraction directory")
        }
        var activated = false
        try {
            extractZip(archive, tempDir)
            val manifestFile = File(tempDir, MANIFEST_NAME)
            if (!manifestFile.isFile) {
                throw ModPackageException("Package is missing component.json")
            }
            val manifest = ComponentManifestParser.parse(manifestFile.readText(Charsets.UTF_8))
            if (manifest.id != info.id || manifest.versionCode != info.versionCode) {
                throw ModPackageException("Manifest does not match the index entry")
            }
            val expectedPaths = manifest.files.keys + MANIFEST_NAME
            val extractedPaths = tempDir.walkTopDown()
                .filter { it.isFile }
                .map { it.relativeTo(tempDir).invariantSeparatorsPath }
                .toSet()
            if (extractedPaths != expectedPaths) {
                throw ModPackageException("Package files do not match the manifest")
            }
            for ((path, expected) in manifest.files) {
                if (!ModFiles.verify(File(tempDir, path), expected)) {
                    throw ModPackageException("Checksum mismatch for $path")
                }
            }
            for (apk in manifest.apks) {
                if (manifest.files[apk.file] != apk.sha256) {
                    throw ModPackageException("APK checksum mismatch for ${apk.file}")
                }
            }
            val target = File(componentDir, info.versionCode.toString())
            if (target.exists()) {
                deleteTree(target)
            }
            if (!tempDir.renameTo(target)) {
                throw IOException("Cannot activate component package")
            }
            activated = true
            componentDir.listFiles()?.forEach { child ->
                if (child.isDirectory && child.name != target.name &&
                    child.name.toLongOrNull() != null
                ) {
                    deleteTree(child)
                }
            }
        } finally {
            if (!activated) {
                deleteTree(tempDir)
            }
        }
    }

    private fun extractZip(archive: File, destination: File) {
        val destinationPath = destination.canonicalFile
        var totalBytes = 0L
        var entryCount = 0
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                entryCount++
                if (entryCount > MAX_ENTRIES) {
                    throw IOException("Package has too many entries")
                }
                val name = entry.name
                if (!isSafeEntryName(name)) {
                    throw ModPackageException("Unsafe path in package: $name")
                }
                val outFile = File(destinationPath, name)
                if (!outFile.canonicalPath.startsWith(destinationPath.path + File.separator)) {
                    throw ModPackageException("Unsafe path in package: $name")
                }
                if (entry.isDirectory) {
                    if (!outFile.isDirectory && !outFile.mkdirs()) {
                        throw IOException("Cannot create package directory")
                    }
                    continue
                }
                outFile.parentFile?.let { parent ->
                    if (!parent.isDirectory && !parent.mkdirs()) {
                        throw IOException("Cannot create package directory")
                    }
                }
                zip.getInputStream(entry).use { input ->
                    outFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            totalBytes += read
                            if (totalBytes > MAX_EXTRACTED_BYTES) {
                                throw IOException("Package is too large")
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }

    private fun isSafeEntryName(name: String): Boolean {
        val trimmed = name.trimEnd('/')
        if (trimmed.isEmpty() || trimmed.startsWith('/') || trimmed.contains('\\')) {
            return false
        }
        if (trimmed.any { it.code < 0x20 }) {
            return false
        }
        return trimmed.split('/').all { it.isNotEmpty() && it != "." && it != ".." }
    }

    private fun deleteTree(file: File) {
        if (!file.exists()) {
            return
        }
        if (file.isDirectory) {
            file.listFiles()?.forEach(::deleteTree)
        }
        file.delete()
    }

    private companion object {
        const val MANIFEST_NAME = "component.json"
        const val PROGRESS_STEP_BYTES = 64L * 1024
        const val MAX_ENTRIES = 2_000
        const val MAX_EXTRACTED_BYTES = 128L * 1024 * 1024
    }
}
