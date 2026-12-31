package aeeL.swl.container

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the clone, launch, space, and data-copy flow. Every wait is a coroutine
 * delay, so a retry that is no longer wanted is cancelled instead of holding a
 * thread for seconds. All operations are serialized by one mutex.
 */
class BoxController(
    private val engine: BoxEngine,
    private val installAttempts: Int = DEFAULT_INSTALL_ATTEMPTS,
    private val retryDelayMillis: Long = DEFAULT_RETRY_DELAY_MS
) {

    private val mutex = Mutex()
    private val _state = MutableStateFlow<BoxState>(BoxState.Idle)
    val state: StateFlow<BoxState> = _state.asStateFlow()

    private val _spaces = MutableStateFlow<SpaceListState>(SpaceListState.Loading)
    val spaces: StateFlow<SpaceListState> = _spaces.asStateFlow()

    private val _copyState = MutableStateFlow<CopyState>(CopyState.Idle)
    val copyState: StateFlow<CopyState> = _copyState.asStateFlow()

    private val _playStats = MutableStateFlow<PlayStats?>(null)
    val playStats: StateFlow<PlayStats?> = _playStats.asStateFlow()

    /** Reloads the launcher-owned play time record; null when unavailable. */
    suspend fun refreshPlayStats() {
        _playStats.value = engine.readPlayStats()
    }

    /** Loads the space list and replaces [spaces] with the result. */
    suspend fun refreshSpaces() {
        mutex.withLock {
            _spaces.value = SpaceListState.Loading
            fetchSpaces()
        }
    }

    /**
     * Creates an empty extra space. The returned space is already present in
     * [spaces] when the result is [CreateSpaceResult.Created].
     */
    suspend fun createSpace(): CreateSpaceResult = mutex.withLock {
        val result = engine.createSpace()
        if (result is CreateSpaceResult.Created) {
            val fresh = engine.listSpaces()
            if (fresh != null) {
                _spaces.value = SpaceListState.Ready(fresh)
            } else {
                val ready = _spaces.value as? SpaceListState.Ready
                if (ready != null) {
                    // Keep the list without fabricating a default-space-less
                    // snapshot when the fresh lookup failed.
                    _spaces.value = SpaceListState.Ready(
                        (ready.spaces.filterNot { it.id == result.space.id } + result.space)
                            .sortedBy { it.id }
                    )
                }
            }
        }
        result
    }

    /**
     * Deletes an extra space and everything owned by it. Default space 0 is
     * always rejected; the caller does not need to pre-check it.
     */
    suspend fun deleteSpace(spaceId: Int): DeleteSpaceResult = mutex.withLock {
        if (spaceId == DEFAULT_SPACE_ID) {
            return@withLock DeleteSpaceResult.Failed(SpaceError.DEFAULT_SPACE_PROTECTED)
        }
        val result = engine.deleteSpace(spaceId)
        if (result == DeleteSpaceResult.Deleted) {
            val fresh = engine.listSpaces()
            if (fresh != null) {
                _spaces.value = SpaceListState.Ready(fresh)
            } else {
                val ready = _spaces.value as? SpaceListState.Ready
                _spaces.value = if (ready != null) {
                    SpaceListState.Ready(ready.spaces.filterNot { it.id == spaceId })
                } else {
                    SpaceListState.Failed(SpaceError.DELETE_FAILED)
                }
            }
        }
        result
    }

    /**
     * Runs the default-space flow. Kept for the current single-space screen;
     * equivalent to `start(DEFAULT_SPACE_ID)`.
     */
    suspend fun start() = start(DEFAULT_SPACE_ID)

    /** Removes legacy Google Play clones from every space; true when all finished. */
    suspend fun cleanupLegacyGms(): Boolean = mutex.withLock {
        try {
            engine.cleanupLegacyGms()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Checks the preconditions, brings the clone of [spaceId] up to date, and
     * launches it. A call made while another operation is still running waits
     * for it, so two actions cannot clone, delete, or copy at the same time.
     */
    suspend fun start(spaceId: Int) {
        mutex.withLock {
            if (!engine.isGameInstalled()) {
                _state.value = BoxState.GameMissing
                return@withLock
            }
            if (spaceId != DEFAULT_SPACE_ID && !engine.spaceExists(spaceId)) {
                _state.value = BoxState.Failed(BoxState.Step.SPACE)
                return@withLock
            }
            _state.value = BoxState.Preparing
            // The container has one fixed pool of proxy process slots for the
            // whole game, and an update rewrites the shared app folder, so
            // stop other spaces before preparing or launching this one.
            stopOtherSpacesSafely(spaceId)
            if (!prepare(spaceId)) {
                _state.value = BoxState.Failed(BoxState.Step.PREPARE)
                return@withLock
            }
            markGameInstalled(spaceId)
            if (!attach(spaceId)) {
                _state.value = BoxState.Failed(BoxState.Step.LAUNCH)
                return@withLock
            }
            _state.value = BoxState.Running
        }
    }

    /**
     * Copies the game data of [sourceId] over [targetId]. While it runs,
     * [copyState] reports [CopyState.Running]; it finishes as
     * [CopyState.Succeeded] or [CopyState.Failed]. Cancelling the caller's
     * coroutine before the copy commits rolls the target back and resets
     * [copyState] to [CopyState.Idle]; if cancellation arrives only after
     * commit, the committed success is returned and kept in [copyState]. The
     * returned result equals the final state.
     */
    suspend fun copySpaceData(sourceId: Int, targetId: Int): CopyResult = mutex.withLock {
        _copyState.value = CopyState.Idle
        val result = try {
            engine.copySpaceData(sourceId, targetId) { progress ->
                _copyState.value = CopyState.Running(sourceId, targetId, progress)
            }
        } catch (e: CancellationException) {
            _copyState.value = CopyState.Idle
            throw e
        } catch (t: Throwable) {
            CopyResult.Failed(
                sourceId = sourceId,
                targetId = targetId,
                error = CopyError.IO_ERROR,
                message = t.message ?: t.javaClass.simpleName
            )
        }
        _copyState.value = when (result) {
            is CopyResult.Success -> CopyState.Succeeded(result)
            is CopyResult.Failed -> CopyState.Failed(
                sourceId = result.sourceId,
                targetId = result.targetId,
                error = result.error,
                message = result.message
            )
        }
        result
    }

    private suspend fun fetchSpaces() {
        val fresh = engine.listSpaces()
        _spaces.value = if (fresh != null) {
            SpaceListState.Ready(fresh)
        } else {
            SpaceListState.Failed(SpaceError.LOAD_FAILED)
        }
    }

    private fun markGameInstalled(spaceId: Int) {
        val ready = _spaces.value as? SpaceListState.Ready ?: return
        var changed = false
        val updated = ready.spaces.map { space ->
            if (space.id == spaceId && !space.gameInstalled) {
                changed = true
                space.copy(gameInstalled = true)
            } else {
                space
            }
        }
        if (changed) {
            _spaces.value = SpaceListState.Ready(updated)
        }
    }

    /**
     * A Play Store update can change the version code or the base APK path. The
     * clone is replaced over the old one so its data survives, like a normal
     * app update.
     */
    private suspend fun prepare(spaceId: Int): Boolean {
        for (attempt in 1..installAttempts) {
            if (attempt > 1) {
                delay(retryDelayMillis)
            }
            if (!needsInstall(spaceId) || installOnce(spaceId)) {
                return true
            }
        }
        return false
    }

    private suspend fun needsInstall(spaceId: Int): Boolean = try {
        engine.cloneNeedsUpdate(spaceId)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        // An unreadable clone record is a reason to install, not a reason to stop.
        true
    }

    private suspend fun installOnce(spaceId: Int): Boolean = try {
        engine.install(spaceId)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        false
    }

    private suspend fun attach(spaceId: Int): Boolean = try {
        engine.launch(spaceId)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        false
    }

    /**
     * The container has one fixed pool of proxy process slots for the whole
     * game, so opening a space stops the guest processes of the other spaces.
     * Their saved data is untouched; closing the current space is just a
     * process stop, not a deletion.
     */
    private suspend fun stopOtherSpacesSafely(spaceId: Int) {
        try {
            engine.stopOtherSpaces(spaceId)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // The launch attempt reports its own failure if no slot is free.
        }
    }

    companion object {
        const val DEFAULT_INSTALL_ATTEMPTS = 6
        const val DEFAULT_RETRY_DELAY_MS = 1000L
    }
}
