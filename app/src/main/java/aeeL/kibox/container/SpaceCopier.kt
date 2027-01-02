package aeeL.kibox.container

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import top.niunaijun.blackbox.core.env.BEnvironment
import top.niunaijun.blackbox.utils.FileUtils as BoxFileUtils

/** Launcher-owned trees under the default space root that copy must never touch. */
internal val DEFAULT_SPACE_HOST_PATHS = setOf(
    "files/logs",
    "files/spaces",
    "files/packages",
    "files/components",
    "kibox",
)

/**
 * Returns the paths excluded from the source tree and protected in the
 * target tree for the external space copy. Only space 0 owns host files, so
 * extra spaces copy their external tree wholesale.
 */
internal fun externalSpaceTreePaths(
    sourceId: Int,
    targetId: Int,
): Pair<Set<String>, Set<String>> {
    val excluded = if (sourceId == DEFAULT_SPACE_ID) DEFAULT_SPACE_HOST_PATHS else emptySet()
    val protectedPaths = if (targetId == DEFAULT_SPACE_ID) DEFAULT_SPACE_HOST_PATHS else emptySet()
    return excluded to protectedPaths
}

/**
 * Copies the game data of one space over another. Every target tree is moved
 * into a temporary backup before the copy starts and restored if any phase
 * fails, so a failed copy does not leave a half-replaced target behind.
 * Launcher-owned paths in space 0 (logs, spaces, package cache, components,
 * and external VM app data) are neither copied over nor deleted. OBB data is
 * not part of a space data copy.
 */
internal class SpaceCopier(private val packageName: String) {

    private data class TreeSpec(
        val phase: CopyPhase,
        val source: File,
        val target: File,
        /** Relative paths under the tree root that are not read from source. */
        val sourceExcludedPaths: Set<String>,
        /** Relative paths under the tree root that are never replaced in target. */
        val targetProtectedPaths: Set<String>
    ) {
        val skipPaths: Set<String> = sourceExcludedPaths + targetProtectedPaths
    }

    private val transactions = ArrayList<TreeTransaction>()
    private var copiedBytes = 0L
    private var copiedFiles = 0
    private var totalBytes = 0L
    private var totalFiles = 0
    private var lastReportedBytes = -1L
    private var lastReportedPhase: CopyPhase? = null

    suspend fun copy(
        sourceId: Int,
        targetId: Int,
        onProgress: (CopyProgress) -> Unit
    ): CopyResult {
        val startedAt = System.currentTimeMillis()
        transactions.clear()
        copiedBytes = 0L
        copiedFiles = 0
        totalBytes = 0L
        totalFiles = 0
        lastReportedBytes = -1L
        lastReportedPhase = null
        try {
            report(CopyPhase.PREPARING, force = true, onProgress = onProgress)
            val specs = plan(sourceId, targetId)
            for (spec in specs) {
                scan(spec.source, "", spec.skipPaths)
            }
            for (spec in specs) {
                coroutineContext.ensureActive()
                report(spec.phase, force = true, onProgress = onProgress)
                val transaction = TreeTransaction(spec.target, spec.targetProtectedPaths)
                transactions.add(transaction)
                transaction.begin()
                copyTree(
                    source = spec.source,
                    target = spec.target,
                    relDir = "",
                    skipPaths = spec.skipPaths,
                    phase = spec.phase,
                    onProgress = onProgress
                )
            }
            coroutineContext.ensureActive()
            val finalPhase = specs.lastOrNull()?.phase ?: CopyPhase.PREPARING
            report(finalPhase, force = true, onProgress = onProgress)
            for (transaction in transactions) {
                transaction.commit()
            }
            transactions.clear()
            return CopyResult.Success(
                sourceId = sourceId,
                targetId = targetId,
                copiedBytes = copiedBytes,
                copiedFiles = copiedFiles,
                durationMillis = System.currentTimeMillis() - startedAt
            )
        } catch (e: CancellationException) {
            rollbackAll()
            throw e
        } catch (t: Throwable) {
            rollbackAll()
            return CopyResult.Failed(
                sourceId = sourceId,
                targetId = targetId,
                error = CopyError.IO_ERROR,
                message = t.message ?: t.javaClass.simpleName
            )
        }
    }

    private fun plan(sourceId: Int, targetId: Int): List<TreeSpec> {
        val (externalExcluded, externalProtected) =
            externalSpaceTreePaths(sourceId, targetId)
        return listOf(
            TreeSpec(
                CopyPhase.INTERNAL,
                BEnvironment.getDataDir(packageName, sourceId),
                BEnvironment.getDataDir(packageName, targetId),
                emptySet(),
                emptySet()
            ),
            TreeSpec(
                CopyPhase.INTERNAL,
                BEnvironment.getDeDataDir(packageName, sourceId),
                BEnvironment.getDeDataDir(packageName, targetId),
                emptySet(),
                emptySet()
            ),
            TreeSpec(
                CopyPhase.EXTERNAL,
                BEnvironment.getExternalSpaceDir(sourceId),
                BEnvironment.getExternalSpaceDir(targetId),
                externalExcluded,
                externalProtected
            )
        )
    }

    private suspend fun scan(dir: File, relDir: String, skipPaths: Set<String>) {
        if (!dir.exists() || isSymlink(dir) || isSkipped(relDir, skipPaths)) {
            return
        }
        if (dir.isFile) {
            totalBytes += dir.length()
            totalFiles++
            return
        }
        if (!dir.isDirectory) {
            return
        }
        coroutineContext.ensureActive()
        val children = dir.listFiles() ?: return
        for (child in children) {
            coroutineContext.ensureActive()
            val rel = childPath(relDir, child.name)
            if (isTempName(child.name) || isSkipped(rel, skipPaths) || isSymlink(child)) {
                continue
            }
            scan(child, rel, skipPaths)
        }
    }

    private suspend fun copyTree(
        source: File,
        target: File,
        relDir: String,
        skipPaths: Set<String>,
        phase: CopyPhase,
        onProgress: (CopyProgress) -> Unit
    ) {
        coroutineContext.ensureActive()
        if (!source.exists() || isSymlink(source) || isSkipped(relDir, skipPaths)) {
            return
        }
        if (source.isFile) {
            copyFile(source, target, phase, onProgress)
            return
        }
        if (!source.isDirectory) {
            return
        }
        if (!target.exists() && !target.mkdirs()) {
            throw IOException("Cannot create directory: $target")
        }
        val children = source.listFiles() ?: return
        for (child in children) {
            coroutineContext.ensureActive()
            val rel = childPath(relDir, child.name)
            if (isTempName(child.name) || isSkipped(rel, skipPaths) || isSymlink(child)) {
                continue
            }
            val destination = File(target, child.name)
            if (child.isDirectory) {
                if (!destination.exists() && !destination.mkdirs()) {
                    throw IOException("Cannot create directory: $destination")
                }
                copyTree(child, destination, rel, skipPaths, phase, onProgress)
            } else if (child.isFile) {
                copyFile(child, destination, phase, onProgress)
            }
        }
    }

    private suspend fun copyFile(
        source: File,
        target: File,
        phase: CopyPhase,
        onProgress: (CopyProgress) -> Unit
    ) {
        coroutineContext.ensureActive()
        val parent = target.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Cannot create directory: $parent")
        }
        FileInputStream(source).use { input ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) {
                        break
                    }
                    output.write(buffer, 0, read)
                    copiedBytes += read
                    report(phase, force = false, onProgress = onProgress)
                }
            }
        }
        target.setLastModified(source.lastModified())
        copiedFiles++
    }

    private fun report(
        phase: CopyPhase,
        force: Boolean,
        onProgress: (CopyProgress) -> Unit
    ) {
        if (!force &&
            phase == lastReportedPhase &&
            copiedBytes - lastReportedBytes < PROGRESS_STEP_BYTES
        ) {
            return
        }
        lastReportedPhase = phase
        lastReportedBytes = copiedBytes
        onProgress(
            CopyProgress(
                phase = phase,
                copiedBytes = copiedBytes,
                totalBytes = totalBytes,
                copiedFiles = copiedFiles,
                totalFiles = totalFiles
            )
        )
    }

    private fun rollbackAll() {
        for (index in transactions.indices.reversed()) {
            try {
                transactions[index].rollback()
            } catch (ignored: Throwable) {
                // Keep trying the remaining trees; a rollback failure must not
                // hide the original copy failure.
            }
        }
        transactions.clear()
    }

    private inner class TreeTransaction(
        private val target: File,
        private val protectedPaths: Set<String>
    ) {
        private val existed = target.exists()
        private val backup = File(target, TMP_PREFIX + UUID.randomUUID().toString().replace("-", ""))
        private var backupCreated = false
        private var beginComplete = false
        private var committed = false

        fun begin() {
            if (target.exists() && !target.isDirectory) {
                throw IOException("Target is not a directory: $target")
            }
            if (!target.exists() && !target.mkdirs()) {
                throw IOException("Cannot create target: $target")
            }
            if (!backup.mkdirs()) {
                throw IOException("Cannot create backup: $backup")
            }
            backupCreated = true
            moveNonProtectedContents(target, "")
            beginComplete = true
        }

        /**
         * Moves every replaceable child into the backup. A directory that
         * contains a protected path stays in place and only its non-protected
         * children are moved, so protected subtrees are never renamed or
         * deleted (directly or as part of a parent backup).
         */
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
            if (!target.isDirectory) {
                if (!existed) {
                    deleteTree(target)
                }
                return
            }
            if (beginComplete) {
                // Old contents are safely in backup, so every other child
                // was created by the interrupted copy.
                deleteNonProtectedContents(target, "")
            }
            if (backupCreated && backup.isDirectory) {
                restoreContents(backup, target, "")
                deleteTree(backup)
                backupCreated = false
            } else if (backup.exists()) {
                deleteTree(backup)
            }
            if (!existed) {
                val remaining = target.listFiles()
                if (remaining != null && remaining.isEmpty()) {
                    target.delete()
                }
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
    }

    private fun move(source: File, target: File) {
        val parent = target.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Cannot create directory: $parent")
        }
        if (source.renameTo(target)) {
            return
        }
        if (source.isDirectory) {
            copyRawTree(source, target)
        } else {
            copyRawFile(source, target)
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

    private fun isSymlink(file: File): Boolean = try {
        BoxFileUtils.isSymlink(file)
    } catch (t: Throwable) {
        true
    }

    private fun isTempName(name: String): Boolean = name.startsWith(TMP_PREFIX)

    private fun childPath(parent: String, name: String): String =
        if (parent.isEmpty()) name else "$parent/$name"

    private fun isExactOrUnder(path: String, root: String): Boolean =
        path == root || path.startsWith("$root/")

    private fun isSkipped(path: String, skipPaths: Set<String>): Boolean =
        path.isNotEmpty() && skipPaths.any { isExactOrUnder(path, it) }

    private fun isProtected(path: String, protectedPaths: Set<String>): Boolean =
        protectedPaths.any { isExactOrUnder(path, it) }

    private fun isProtectedOrAncestor(path: String, protectedPaths: Set<String>): Boolean =
        protectedPaths.any { it == path || it.startsWith("$path/") }

    private companion object {
        const val TMP_PREFIX = ".kibox_space_copy_"
        const val BUFFER_SIZE = 64 * 1024
        const val PROGRESS_STEP_BYTES = 256L * 1024L
    }
}
