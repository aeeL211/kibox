package aeeL.kibox.mods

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
 * Downloads, verifies, caches and extracts `.kmod` packages. Archives live in
 * the host package cache outside extracted packages, so reinstalling the APK
 * reuses both without a network request.
 */
class ModPackageManager(
    private val filesDir: File,
    private val cacheDir: File,
    private val packagesDir: File = File(filesDir, "packages"),
    private val mirrorPackagesDir: File? = null,
) {
    private val store = ModStore(filesDir, cacheDir)

    /** Returns a cached archive matching the index size and sha256, if any. */
    fun findCached(info: ModPackageInfo): File? {
        val name = "${info.id}-${info.versionCode}.kmod"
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
        info: ModPackageInfo,
        onState: suspend (PackageState) -> Unit,
        refreshInfo: suspend () -> ModPackageInfo? = { null },
    ) {
        var current = info
        val cached = findCached(current)
        val archive = cached ?: try {
            download(current, onState)
        } catch (e: IOException) {
            val refreshed = refreshInfo()
            if (refreshed == null || refreshed == current) throw e
            current = refreshed
            download(current, onState)
        }
        onState(PackageState.Downloading(Phase.EXTRACTING, current.size, current.size))
        withContext(Dispatchers.IO) { extractAndActivate(current, archive) }
    }

    private suspend fun download(
        info: ModPackageInfo,
        onState: suspend (PackageState) -> Unit,
    ): File {
        onState(PackageState.Downloading(Phase.DOWNLOADING, 0L, info.size))
        val temp = withContext(Dispatchers.IO) { downloadToTemp(info, onState) }
        onState(PackageState.Downloading(Phase.VERIFYING, info.size, info.size))
        return withContext(Dispatchers.IO) { promoteCached(temp, info) }
    }

    /** Extracts cached packages that are missing from internal storage, offline. */
    suspend fun restoreCached(index: Map<String, ModPackageInfo>) {
        for ((id, info) in index) {
            val active = store.activePackage(id)
            if (active != null) {
                pruneOldArchives(
                    listOfNotNull(packagesDir, mirrorPackagesDir),
                    id,
                    "kmod",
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

    /** Removes extracted packages, per-space state, and cached archives for [id]. */
    fun remove(id: String) {
        deleteTree(File(filesDir, "mods/$id"))
        deleteTree(File(filesDir, "mod_state/$id"))
        for (dir in listOfNotNull(packagesDir, mirrorPackagesDir)) {
            dir.listFiles()?.forEach { file ->
                if (file.name.startsWith("$id-") && file.name.endsWith(".kmod")) {
                    file.delete()
                }
            }
        }
    }

    private suspend fun downloadToTemp(
        info: ModPackageInfo,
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

    private fun promoteCached(temp: File, info: ModPackageInfo): File {
        val target = File(packagesDir, "${info.id}-${info.versionCode}.kmod")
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
    fun extractAndActivate(info: ModPackageInfo, archive: File) {
        val modDir = File(filesDir, "mods/${info.id}")
        if (!modDir.isDirectory && !modDir.mkdirs()) {
            throw IOException("Cannot create mod directory")
        }
        val tempDir = File.createTempFile(".extract-", ".tmp", modDir)
        if (!tempDir.delete() || !tempDir.mkdirs()) {
            throw IOException("Cannot create extraction directory")
        }
        var activated = false
        try {
            extractZip(archive, tempDir)
            val manifestFile = File(tempDir, "mod.json")
            if (!manifestFile.isFile) {
                throw ModPackageException("Package is missing mod.json")
            }
            val manifest = ModManifestParser.parse(manifestFile.readText(Charsets.UTF_8))
            if (manifest.id != info.id || manifest.game != info.game ||
                manifest.versionCode != info.versionCode
            ) {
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
            val target = File(modDir, info.versionCode.toString())
            if (target.exists()) {
                deleteTree(target)
            }
            if (!tempDir.renameTo(target)) {
                throw IOException("Cannot activate mod package")
            }
            activated = true
            modDir.listFiles()?.forEach { child ->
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
        const val MANIFEST_NAME = "mod.json"
        const val PROGRESS_STEP_BYTES = 64L * 1024
        const val MAX_ENTRIES = 2_000
        const val MAX_EXTRACTED_BYTES = 128L * 1024 * 1024
    }
}
