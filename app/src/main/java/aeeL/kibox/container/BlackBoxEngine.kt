package aeeL.kibox.container

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment

/**
 * [BoxEngine] backed by BlackBoxCore. Every call that touches a space or the
 * clone reads, copies, or deletes files, so it runs off the main thread.
 * Games are addressed by package name; spaces are shared by every game.
 */
class BlackBoxEngine(private val context: Context) : BoxEngine {

    override fun isGameInstalled(packageName: String): Boolean = try {
        packageInfo(packageName)
        true
    } catch (t: Throwable) {
        false
    }

    override suspend fun isCloneInstalled(packageName: String, spaceId: Int): Boolean =
        withContext(Dispatchers.IO) {
            cloneInstalled(packageName, spaceId)
        }

    override suspend fun cloneNeedsUpdate(packageName: String, spaceId: Int): Boolean =
        withContext(Dispatchers.IO) {
            val real = try {
                packageInfo(packageName)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // The device original is gone. A clone that is already in the
                // space stays usable; a missing clone has to be installed.
                return@withContext !cloneInstalled(packageName, spaceId)
            }
            val clone = try {
                BlackBoxCore.getBPackageManager().getPackageInfo(packageName, 0, spaceId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                null
            } ?: return@withContext true
            if (PackageInfoCompat.getLongVersionCode(clone) !=
                PackageInfoCompat.getLongVersionCode(real)
            ) {
                return@withContext true
            }
            clone.applicationInfo?.sourceDir != real.applicationInfo?.sourceDir ||
                splitPaths(clone.applicationInfo) != splitPaths(real.applicationInfo)
        }

    override suspend fun install(packageName: String, spaceId: Int): Boolean =
        withContext(Dispatchers.IO) {
            val result = try {
                BlackBoxCore.get().installPackageAsUser(packageName, spaceId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                null
            }
            result != null && result.success
        }

    override suspend fun launch(packageName: String, spaceId: Int): Boolean =
        withContext(Dispatchers.IO) {
            try {
                BlackBoxCore.get().launchApk(packageName, spaceId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                false
            }
        }

    override suspend fun isRunning(packageName: String, spaceId: Int): Boolean =
        withContext(Dispatchers.IO) {
            try {
                BlackBoxCore.isRunningApplication(packageName, spaceId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                false
            }
        }

    override suspend fun stopOtherGuests(
        packages: Collection<String>,
        keepPackage: String,
        keepSpaceId: Int
    ) = withContext(Dispatchers.IO) {
        val users = try {
            BlackBoxCore.get().getUsers()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            emptyList()
        }
        // Include the kept space even when the user service could not be read,
        // so other games in that space lose their process as well.
        val spaceIds = (users.map { it.id } + keepSpaceId).distinct()
        for (spaceId in spaceIds) {
            for (packageName in packages) {
                if (spaceId == keepSpaceId && packageName == keepPackage) {
                    continue
                }
                try {
                    BlackBoxCore.get().stopPackage(packageName, spaceId)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    // Keep stopping the remaining processes; one dead process
                    // record must not block launching the chosen game.
                }
            }
        }
    }

    override suspend fun stopPackage(packageName: String, spaceId: Int) =
        withContext(Dispatchers.IO) {
            try {
                BlackBoxCore.get().stopPackage(packageName, spaceId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // A dead process record must not block editing the saved data.
            }
        }

    override suspend fun listSpaces(): List<SpaceInfo>? = withContext(Dispatchers.IO) {
        val users = try {
            BlackBoxCore.get().getUsers()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            emptyList()
        }
        // The default space must exist in every healthy session, so an empty
        // list means the user service could not be read.
        if (users.isEmpty()) {
            return@withContext null
        }
        users.sortedBy { it.id }.map { user ->
            SpaceInfo(
                id = user.id,
                name = spaceName(user.id, user.name),
                isDefault = user.id == DEFAULT_SPACE_ID
            )
        }
    }

    override suspend fun spaceExists(spaceId: Int): Boolean = withContext(Dispatchers.IO) {
        if (spaceId < 0) {
            return@withContext false
        }
        try {
            BlackBoxCore.get().userExists(spaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            false
        }
    }

    override suspend fun createSpace(): CreateSpaceResult = withContext(Dispatchers.IO) {
        try {
            val users = BlackBoxCore.get().getUsers()
            if (users.isEmpty()) {
                return@withContext CreateSpaceResult.Failed(SpaceError.CREATE_FAILED)
            }
            val maxId = users.maxOf { it.id }
            if (maxId == Int.MAX_VALUE) {
                return@withContext CreateSpaceResult.Failed(SpaceError.CREATE_FAILED)
            }
            var nextId = maxId + 1
            while (BlackBoxCore.get().userExists(nextId)) {
                if (nextId == Int.MAX_VALUE) {
                    return@withContext CreateSpaceResult.Failed(SpaceError.CREATE_FAILED)
                }
                nextId++
            }
            if (nextId <= DEFAULT_SPACE_ID) {
                return@withContext CreateSpaceResult.Failed(SpaceError.CREATE_FAILED)
            }
            val info = BlackBoxCore.get().createUser(nextId)
                ?: return@withContext CreateSpaceResult.Failed(SpaceError.CREATE_FAILED)
            CreateSpaceResult.Created(
                SpaceInfo(
                    id = info.id,
                    name = spaceName(info.id, info.name),
                    isDefault = info.id == DEFAULT_SPACE_ID
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            CreateSpaceResult.Failed(SpaceError.CREATE_FAILED)
        }
    }

    override suspend fun deleteSpace(spaceId: Int): DeleteSpaceResult =
        withContext(Dispatchers.IO) {
            if (spaceId == DEFAULT_SPACE_ID) {
                return@withContext DeleteSpaceResult.Failed(SpaceError.DEFAULT_SPACE_PROTECTED)
            }
            if (spaceId < 0) {
                return@withContext DeleteSpaceResult.Failed(SpaceError.SPACE_NOT_FOUND)
            }
            try {
                val users = BlackBoxCore.get().getUsers()
                if (users.isEmpty()) {
                    return@withContext DeleteSpaceResult.Failed(SpaceError.DELETE_FAILED)
                }
                if (users.none { it.id == spaceId }) {
                    return@withContext DeleteSpaceResult.Failed(SpaceError.SPACE_NOT_FOUND)
                }
                BlackBoxCore.get().deleteUser(spaceId)
                val after = BlackBoxCore.get().getUsers()
                if (after.isEmpty() || after.any { it.id == spaceId }) {
                    return@withContext DeleteSpaceResult.Failed(SpaceError.DELETE_FAILED)
                }
                DeleteSpaceResult.Deleted
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                DeleteSpaceResult.Failed(SpaceError.DELETE_FAILED)
            }
        }

    override suspend fun copySpaceData(
        packageName: String,
        sourceId: Int,
        targetId: Int,
        onProgress: (CopyProgress) -> Unit
    ): CopyResult {
        var committed: CopyResult.Success? = null
        return try {
            withContext(Dispatchers.IO) {
                if (sourceId == targetId) {
                    return@withContext CopyResult.Failed(
                        sourceId, targetId, CopyError.SAME_SPACE
                    )
                }
                if (sourceId < 0 || targetId < 0) {
                    return@withContext CopyResult.Failed(
                        sourceId, targetId, CopyError.SPACE_NOT_FOUND
                    )
                }
                try {
                    val users = BlackBoxCore.get().getUsers()
                    if (users.none { it.id == sourceId } ||
                        users.none { it.id == targetId }
                    ) {
                        return@withContext CopyResult.Failed(
                            sourceId, targetId, CopyError.SPACE_NOT_FOUND
                        )
                    }
                    // Only the destination space's guest processes are stopped; the
                    // source stays available and other spaces are untouched.
                    BlackBoxCore.get().stopPackage(packageName, targetId)
                    val result = SpaceCopier(packageName)
                        .copy(sourceId, targetId, onProgress)
                    if (result is CopyResult.Success) {
                        committed = result
                    }
                    result
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    CopyResult.Failed(
                        sourceId,
                        targetId,
                        CopyError.IO_ERROR,
                        t.message ?: t.javaClass.simpleName
                    )
                }
            }
        } catch (e: CancellationException) {
            // The backups are gone once the copy commits. Report that success
            // instead of claiming a rollback that can no longer happen.
            committed ?: throw e
        }
    }

    override suspend fun exportSpaceData(
        packageName: String,
        spaceId: Int,
        output: OutputStream
    ): SpaceArchiveResult = withContext(Dispatchers.IO) {
        try {
            val users = BlackBoxCore.get().getUsers()
            if (users.none { it.id == spaceId }) {
                return@withContext SpaceArchiveResult.Failed(SpaceArchiveError.SPACE_NOT_FOUND)
            }
            archiveResult {
                exportSpaceArchive(packageName, spaceTrees(packageName, spaceId), output)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            SpaceArchiveResult.Failed(
                SpaceArchiveError.IO_ERROR,
                t.message ?: t.javaClass.simpleName
            )
        }
    }

    override suspend fun importSpaceData(
        packageName: String,
        spaceId: Int,
        input: InputStream
    ): SpaceArchiveResult = withContext(Dispatchers.IO) {
        try {
            val users = BlackBoxCore.get().getUsers()
            if (users.none { it.id == spaceId }) {
                return@withContext SpaceArchiveResult.Failed(SpaceArchiveError.SPACE_NOT_FOUND)
            }
            BlackBoxCore.get().stopPackage(packageName, spaceId)
            archiveResult {
                importSpaceArchive(packageName, spaceTrees(packageName, spaceId), input)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            SpaceArchiveResult.Failed(
                SpaceArchiveError.IO_ERROR,
                t.message ?: t.javaClass.simpleName
            )
        }
    }

    private fun archiveResult(block: () -> SpaceArchiveResult.Success): SpaceArchiveResult = try {
        block()
    } catch (e: InvalidArchiveException) {
        SpaceArchiveResult.Failed(SpaceArchiveError.INVALID_ARCHIVE, e.message)
    } catch (t: Throwable) {
        SpaceArchiveResult.Failed(
            SpaceArchiveError.IO_ERROR,
            t.message ?: t.javaClass.simpleName
        )
    }

    private fun spaceTrees(packageName: String, spaceId: Int): List<SpaceDataTree> {
        val hostPaths =
            if (spaceId == DEFAULT_SPACE_ID) DEFAULT_SPACE_HOST_PATHS else emptySet()
        return listOf(
            SpaceDataTree("data", BEnvironment.getDataDir(packageName, spaceId)),
            SpaceDataTree("de", BEnvironment.getDeDataDir(packageName, spaceId)),
            SpaceDataTree(
                "external",
                BEnvironment.getExternalSpaceDir(spaceId),
                excludedPaths = hostPaths,
                protectedPaths = hostPaths,
            ),
        )
    }

    override suspend fun installComponentApk(
        apk: File,
        packageName: String,
        spaceId: Int
    ): Boolean = withContext(Dispatchers.IO) {
        val result = try {
            BlackBoxCore.get().installPackageAsUser(apk, spaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
        result != null && result.success && packageVersionName(packageName, spaceId) != null
    }

    override suspend fun componentVersionName(packageName: String, spaceId: Int): String? =
        withContext(Dispatchers.IO) {
            packageVersionName(packageName, spaceId)
        }

    override suspend fun uninstallComponent(packageName: String, spaceId: Int): Boolean =
        withContext(Dispatchers.IO) {
            try {
                BlackBoxCore.get().uninstallPackageAsUser(packageName, spaceId)
                packageVersionName(packageName, spaceId) == null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                false
            }
        }

    override suspend fun startComponentActivity(
        packageName: String,
        className: String,
        data: String?,
        spaceId: Int,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val intent = Intent().apply {
                component = ComponentName(packageName, className)
                if (data != null) {
                    action = Intent.ACTION_VIEW
                    this.data = Uri.parse(data)
                }
            }
            val resolved = BlackBoxCore.getBPackageManager().resolveActivity(
                intent, PackageManager.GET_ACTIVITIES, null, spaceId
            )
            if (resolved == null) {
                return@withContext false
            }
            BlackBoxCore.get().startActivity(intent, spaceId)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            false
        }
    }

    private fun packageVersionName(packageName: String, spaceId: Int): String? = try {
        BlackBoxCore.getBPackageManager().getPackageInfo(packageName, 0, spaceId)?.versionName
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        null
    }

    private fun cloneInstalled(packageName: String, spaceId: Int): Boolean = try {
        BlackBoxCore.get().isInstalled(packageName, spaceId)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        false
    }

    private fun spaceName(id: Int, stored: String?): String =
        stored?.takeIf { it.isNotEmpty() }
            ?: if (id == DEFAULT_SPACE_ID) "Default" else "Space $id"

    private fun splitPaths(info: ApplicationInfo?): List<String> =
        info?.splitSourceDirs?.filterNotNull()?.sorted().orEmpty()

    private fun packageInfo(packageName: String): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
        }
}
