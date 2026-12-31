package aeeL.swl.container

import aeeL.swl.game.Game
import aeeL.swl.game.GuestGame
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore

/**
 * [BoxEngine] backed by BlackBoxCore. Every call that touches a space or the
 * clone reads, copies, or deletes files, so it runs off the main thread.
 */
class BlackBoxEngine(private val context: Context, private val game: GuestGame = Game.current) :
    BoxEngine {

    override fun isGameInstalled(): Boolean = try {
        packageInfo()
        true
    } catch (t: Throwable) {
        false
    }

    override suspend fun cloneNeedsUpdate(spaceId: Int): Boolean =
        withContext(Dispatchers.IO) {
            val real = try {
                packageInfo()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // The store copy vanished between the check and now.
                return@withContext true
            }
            val clone = try {
                BlackBoxCore.getBPackageManager().getPackageInfo(game.packageName, 0, spaceId)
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

    override suspend fun install(spaceId: Int): Boolean = withContext(Dispatchers.IO) {
        val result = try {
            BlackBoxCore.get().installPackageAsUser(game.packageName, spaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
        result != null && result.success
    }

    override suspend fun launch(spaceId: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            BlackBoxCore.get().launchApk(game.packageName, spaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Removes Google Play Services and related Google app clones that older
     * builds installed into spaces. Game saves live in a separate package tree
     * and are left untouched.
     */
    override suspend fun cleanupLegacyGms(): Boolean = withContext(Dispatchers.IO) {
        val users = try {
            BlackBoxCore.get().getUsers()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return@withContext false
        }
        if (users.isEmpty()) {
            return@withContext false
        }
        var removed = true
        for (user in users) {
            try {
                if (!BlackBoxCore.get().uninstallGms(user.id)) {
                    removed = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                removed = false
            }
        }
        removed
    }

    override suspend fun stopOtherSpaces(keepSpaceId: Int) = withContext(Dispatchers.IO) {
        val users = try {
            BlackBoxCore.get().getUsers()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            emptyList()
        }
        for (user in users) {
            if (user.id == keepSpaceId) {
                continue
            }
            try {
                BlackBoxCore.get().stopPackage(game.packageName, user.id)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Keep stopping the remaining spaces; one dead process record
                // must not block launching the chosen space.
            }
        }
    }

    override suspend fun stopSpace(spaceId: Int) = withContext(Dispatchers.IO) {
        try {
            BlackBoxCore.get().stopPackage(game.packageName, spaceId)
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
            val installed = try {
                BlackBoxCore.get().isInstalled(game.packageName, user.id)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                false
            }
            SpaceInfo(
                id = user.id,
                name = spaceName(user.id, user.name),
                isDefault = user.id == DEFAULT_SPACE_ID,
                gameInstalled = installed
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
                    isDefault = info.id == DEFAULT_SPACE_ID,
                    gameInstalled = false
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
                    BlackBoxCore.get().stopPackage(game.packageName, targetId)
                    val result = SpaceCopier(game.packageName)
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

    override suspend fun readPlayStats(): PlayStats? = withContext(Dispatchers.IO) {
        PlayStatsStore.forHost(context).read()
    }

    private fun spaceName(id: Int, stored: String?): String =
        stored?.takeIf { it.isNotEmpty() }
            ?: if (id == DEFAULT_SPACE_ID) "Default" else "Space $id"

    private fun splitPaths(info: ApplicationInfo?): List<String> =
        info?.splitSourceDirs?.filterNotNull()?.sorted().orEmpty()

    private fun packageInfo(): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                game.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(game.packageName, 0)
        }
}
