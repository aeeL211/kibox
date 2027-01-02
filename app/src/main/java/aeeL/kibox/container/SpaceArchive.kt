package aeeL.kibox.container

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONException
import org.json.JSONObject

enum class SpaceArchiveError { SPACE_NOT_FOUND, INVALID_ARCHIVE, IO_ERROR }

sealed interface SpaceArchiveResult {
    data class Success(val files: Int, val bytes: Long) : SpaceArchiveResult
    data class Failed(
        val error: SpaceArchiveError,
        val message: String? = null
    ) : SpaceArchiveResult
}

/** One on-disk tree and the prefix it uses inside a space ZIP backup. */
internal data class SpaceDataTree(
    val prefix: String,
    val root: File,
    val excludedPaths: Set<String> = emptySet(),
    val protectedPaths: Set<String> = emptySet(),
)

internal class InvalidArchiveException(message: String) : IOException(message)

private const val ARCHIVE_FORMAT = 1
private const val MANIFEST_NAME = "manifest.json"
private const val MAX_MANIFEST_BYTES = 64 * 1024
private const val BUFFER_SIZE = 64 * 1024
private const val ARCHIVE_TMP_PREFIX = ".kibox_space_"
private const val IMPORT_TMP_PREFIX = ".kibox_space_import_"

internal fun exportSpaceArchive(
    packageName: String,
    trees: List<SpaceDataTree>,
    output: OutputStream,
): SpaceArchiveResult.Success {
    val stats = ExportStats()
    ZipOutputStream(BufferedOutputStream(output)).use { zip ->
        zip.putNextEntry(ZipEntry(MANIFEST_NAME))
        zip.write(manifestBytes(packageName))
        zip.closeEntry()
        for (tree in trees) {
            writeTree(zip, tree, tree.root, "", stats)
        }
        zip.finish()
    }
    return SpaceArchiveResult.Success(stats.files, stats.bytes)
}

private class ExportStats {
    var files = 0
    var bytes = 0L
}

private fun writeTree(
    zip: ZipOutputStream,
    tree: SpaceDataTree,
    dir: File,
    relDir: String,
    stats: ExportStats,
) {
    if (!dir.exists() || isSymlink(dir) || isSkipped(relDir, tree.excludedPaths)) {
        return
    }
    if (!dir.isDirectory) {
        return
    }
    val children = dir.listFiles() ?: return
    for (child in children.sortedBy { it.name }) {
        val rel = childPath(relDir, child.name)
        if (isSkipped(rel, tree.excludedPaths) || isSymlink(child) ||
            child.name.startsWith(ARCHIVE_TMP_PREFIX)
        ) {
            continue
        }
        if (child.name.contains('\\') || child.name == "." || child.name == "..") {
            throw IOException("Unsupported file name: ${child.name}")
        }
        val entryName = "${tree.prefix}/$rel"
        if (child.isDirectory) {
            zip.putNextEntry(ZipEntry("$entryName/"))
            zip.closeEntry()
            writeTree(zip, tree, child, rel, stats)
        } else if (child.isFile) {
            val input = FileInputStream(child)
            try {
                zip.putNextEntry(ZipEntry(entryName))
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) {
                        break
                    }
                    zip.write(buffer, 0, read)
                    stats.bytes += read
                }
                zip.closeEntry()
            } finally {
                input.close()
            }
            stats.files++
        }
    }
}

internal fun importSpaceArchive(
    packageName: String,
    trees: List<SpaceDataTree>,
    input: InputStream,
): SpaceArchiveResult.Success {
    val byPrefix = trees.associateBy { it.prefix }
    if (byPrefix.size != trees.size || byPrefix.isEmpty()) {
        throw IOException("Invalid tree list")
    }
    val transactions = ArrayList<ImportTransaction>()
    var files = 0
    var bytes = 0L
    try {
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            val first = zip.nextEntry ?: throw InvalidArchiveException("Empty archive")
            if (first.isDirectory || first.name != MANIFEST_NAME) {
                throw InvalidArchiveException("Missing manifest")
            }
            parseManifest(readManifest(zip), packageName)
            zip.closeEntry()
            for (tree in trees) {
                val transaction = ImportTransaction(tree.root, tree.protectedPaths)
                transactions.add(transaction)
                transaction.begin()
            }
            val seen = HashSet<String>()
            while (true) {
                val entry = zip.nextEntry ?: break
                val isDir = entry.name.endsWith("/")
                val clean = if (isDir) entry.name.dropLast(1) else entry.name
                validateEntryName(clean)
                if (clean == MANIFEST_NAME) {
                    throw InvalidArchiveException("Duplicate manifest")
                }
                val slash = clean.indexOf('/')
                if (slash <= 0 || slash == clean.length - 1) {
                    throw InvalidArchiveException("Unknown entry: ${entry.name}")
                }
                val prefix = clean.substring(0, slash)
                val rel = clean.substring(slash + 1)
                val tree = byPrefix[prefix]
                    ?: throw InvalidArchiveException("Unknown tree: $prefix")
                if (isProtected(rel, tree.protectedPaths) ||
                    (!isDir && isProtectedOrAncestor(rel, tree.protectedPaths))
                ) {
                    throw InvalidArchiveException("Protected path: ${entry.name}")
                }
                if (!seen.add(if (isDir) "$clean/" else clean)) {
                    throw InvalidArchiveException("Duplicate entry: ${entry.name}")
                }
                val destination = resolveInside(tree.root, rel)
                if (isDir) {
                    if (destination.exists() && !destination.isDirectory) {
                        throw IOException("Not a directory: $destination")
                    }
                    if (!destination.exists() && !destination.mkdirs()) {
                        throw IOException("Cannot create directory: $destination")
                    }
                } else {
                    if (destination.isDirectory) {
                        throw IOException("Not a file: $destination")
                    }
                    val parent = destination.parentFile
                    if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
                        throw IOException("Cannot create directory: $parent")
                    }
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) {
                                break
                            }
                            output.write(buffer, 0, read)
                            bytes += read
                        }
                    }
                    files++
                }
                zip.closeEntry()
            }
        }
        for (transaction in transactions) {
            transaction.commit()
        }
        transactions.clear()
        return SpaceArchiveResult.Success(files, bytes)
    } catch (t: Throwable) {
        for (index in transactions.indices.reversed()) {
            try {
                transactions[index].rollback()
            } catch (ignored: Throwable) {
                // Keep restoring the remaining trees; a rollback failure must
                // not hide the import failure.
            }
        }
        throw t
    }
}

private fun manifestBytes(packageName: String): ByteArray =
    JSONObject()
        .put("format", ARCHIVE_FORMAT)
        .put("packageName", packageName)
        .toString()
        .toByteArray(Charsets.UTF_8)

private fun readManifest(zip: ZipInputStream): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
        val read = zip.read(buffer)
        if (read < 0) {
            break
        }
        if (out.size() + read > MAX_MANIFEST_BYTES) {
            throw InvalidArchiveException("Manifest too large")
        }
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

private fun parseManifest(bytes: ByteArray, packageName: String) {
    val json = try {
        JSONObject(String(bytes, Charsets.UTF_8))
    } catch (e: JSONException) {
        throw InvalidArchiveException("Invalid manifest")
    }
    if (json.optInt("format") != ARCHIVE_FORMAT) {
        throw InvalidArchiveException("Unsupported format")
    }
    if (json.optString("packageName") != packageName) {
        throw InvalidArchiveException("Package mismatch")
    }
}

private fun validateEntryName(name: String) {
    if (name.isEmpty() || name.length > 4096) {
        throw InvalidArchiveException("Invalid entry name")
    }
    if (name.startsWith('/') || name.contains('\\') || name.contains('\u0000')) {
        throw InvalidArchiveException("Invalid entry name")
    }
    if (name.any { it.code < 0x20 }) {
        throw InvalidArchiveException("Invalid entry name")
    }
    val parts = name.split('/')
    if (parts.any { it.isEmpty() || it == "." || it == ".." }) {
        throw InvalidArchiveException("Invalid entry name")
    }
}

private fun resolveInside(root: File, rel: String): File {
    val canonicalRoot = root.canonicalFile
    val destination = File(root, rel)
    val canonical = destination.canonicalFile
    if (canonical != canonicalRoot &&
        !canonical.path.startsWith(canonicalRoot.path + File.separator)
    ) {
        throw InvalidArchiveException("Entry escapes target root: $rel")
    }
    return destination
}

private fun isSkipped(path: String, excludedPaths: Set<String>): Boolean =
    path.isNotEmpty() && excludedPaths.any { isExactOrUnder(path, it) }

private fun isProtected(path: String, protectedPaths: Set<String>): Boolean =
    protectedPaths.any { isExactOrUnder(path, it) }

private fun isProtectedOrAncestor(path: String, protectedPaths: Set<String>): Boolean =
    protectedPaths.any { it == path || it.startsWith("$path/") }

private fun isExactOrUnder(path: String, root: String): Boolean =
    path == root || path.startsWith("$root/")

private fun childPath(parent: String, name: String): String =
    if (parent.isEmpty()) name else "$parent/$name"

private fun isSymlink(file: File): Boolean = try {
    val parent = file.parentFile?.canonicalFile
    val entry = if (parent != null) File(parent, file.name) else file
    entry.canonicalFile != entry.absoluteFile
} catch (t: Throwable) {
    true
}

/**
 * Moves a target tree's old contents into a backup inside the tree before an
 * import writes into it, so any failure restores the previous data. Protected
 * host paths are never moved or deleted.
 */
private class ImportTransaction(
    private val root: File,
    private val protectedPaths: Set<String>,
) {
    private val existed = root.exists()
    private val backup = File(
        root,
        IMPORT_TMP_PREFIX + UUID.randomUUID().toString().replace("-", "")
    )
    private var backupCreated = false
    private var beginComplete = false
    private var committed = false

    fun begin() {
        if (root.exists() && !root.isDirectory) {
            throw IOException("Target is not a directory: $root")
        }
        if (!root.exists() && !root.mkdirs()) {
            throw IOException("Cannot create target: $root")
        }
        if (!backup.mkdirs()) {
            throw IOException("Cannot create backup: $backup")
        }
        backupCreated = true
        moveNonProtectedContents(root, "")
        beginComplete = true
    }

    fun commit() {
        if (backupCreated) {
            deleteTree(backup)
            backupCreated = false
        }
        committed = true
    }

    fun rollback() {
        if (committed) {
            return
        }
        if (!root.isDirectory) {
            if (!existed) {
                deleteTree(root)
            }
            return
        }
        if (beginComplete) {
            deleteNonProtectedContents(root, "")
        }
        if (backupCreated && backup.isDirectory) {
            restoreContents(backup, root, "")
            deleteTree(backup)
            backupCreated = false
        } else if (backup.exists()) {
            deleteTree(backup)
        }
        if (!existed) {
            val remaining = root.listFiles()
            if (remaining != null && remaining.isEmpty()) {
                root.delete()
            }
        }
    }

    private fun moveNonProtectedContents(dir: File, relDir: String) {
        val children = dir.listFiles() ?: throw IOException("Cannot list directory: $dir")
        for (child in children) {
            if (child.name == backup.name) {
                continue
            }
            val rel = childPath(relDir, child.name)
            if (isProtectedOrAncestor(rel, protectedPaths)) {
                if (isProtected(rel, protectedPaths)) {
                    continue
                }
                if (child.isDirectory && !isSymlink(child)) {
                    val backupDir = File(backup, rel)
                    if (!backupDir.exists() && !backupDir.mkdirs()) {
                        throw IOException("Cannot create backup directory: $backupDir")
                    }
                    moveNonProtectedContents(child, rel)
                }
                continue
            }
            move(child, File(backup, rel))
        }
    }

    private fun deleteNonProtectedContents(dir: File, relDir: String) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.name == backup.name) {
                continue
            }
            val rel = childPath(relDir, child.name)
            if (isProtected(rel, protectedPaths)) {
                continue
            }
            if (isProtectedOrAncestor(rel, protectedPaths) &&
                child.isDirectory &&
                !isSymlink(child)
            ) {
                deleteNonProtectedContents(child, rel)
            } else {
                deleteTree(child)
            }
        }
    }

    private fun restoreContents(sourceDir: File, targetDir: File, relDir: String) {
        val children = sourceDir.listFiles() ?: return
        for (child in children) {
            val rel = childPath(relDir, child.name)
            val destination = File(targetDir, child.name)
            if (child.isDirectory && !isSymlink(child)) {
                if (!destination.exists() && !destination.mkdirs()) {
                    throw IOException("Cannot restore directory: $destination")
                }
                restoreContents(child, destination, rel)
                child.delete()
            } else {
                if (destination.exists()) {
                    deleteTree(destination)
                }
                move(child, destination)
            }
        }
    }

    private fun move(source: File, target: File) {
        val parent = target.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Cannot create directory: $parent")
        }
        if (source.renameTo(target)) {
            return
        }
        val temp = File(
            parent,
            ".kibox_space_move_${UUID.randomUUID().toString().replace("-", "")}"
        )
        try {
            if (source.isDirectory && !isSymlink(source)) {
                copyRawTree(source, temp)
            } else {
                copyRawFile(source, temp)
            }
            if (!temp.renameTo(target)) {
                throw IOException("Cannot move file into place: $target")
            }
        } catch (t: Throwable) {
            deleteTree(temp)
            throw t
        }
        deleteTree(source)
    }

    private fun copyRawTree(source: File, target: File) {
        if (!target.exists() && !target.mkdirs()) {
            throw IOException("Cannot create directory: $target")
        }
        val children = source.listFiles() ?: return
        for (child in children) {
            val destination = File(target, child.name)
            if (child.isDirectory && !isSymlink(child)) {
                copyRawTree(child, destination)
            } else if (child.isFile) {
                copyRawFile(child, destination)
            }
        }
    }

    private fun copyRawFile(source: File, target: File) {
        FileInputStream(source).use { input ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) {
                        break
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
    }

    private fun deleteTree(file: File) {
        if (!file.exists()) {
            return
        }
        if (file.isDirectory && !isSymlink(file)) {
            val children = file.listFiles()
            if (children != null) {
                for (child in children) {
                    deleteTree(child)
                }
            }
        }
        file.delete()
    }
}
