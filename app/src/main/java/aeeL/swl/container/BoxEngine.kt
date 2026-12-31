package aeeL.swl.container

/**
 * The container operations the launcher performs. Kept as an interface so the
 * controller can be tested on the JVM without a device or a running engine.
 * Every space is a BlackBox user id; space 0 is the default, legacy layout.
 */
interface BoxEngine {

    /** True when the original game is installed on the device. */
    fun isGameInstalled(): Boolean

    /**
     * True when [spaceId] has no clone, a different version, or a different
     * APK path than the installed original.
     */
    suspend fun cloneNeedsUpdate(spaceId: Int): Boolean

    /** One install attempt for [spaceId]. Failures are reported as `false`. */
    suspend fun install(spaceId: Int): Boolean

    /** One launch attempt for [spaceId]. Failures are reported as `false`. */
    suspend fun launch(spaceId: Int): Boolean

    /**
     * Removes Google Play Services/app clones left by older builds from every
     * space. Returns `true` when the cleanup finished for every space.
     */
    suspend fun cleanupLegacyGms(): Boolean

    /**
     * Stops the guest processes of every existing space except [keepSpaceId].
     * The container has a fixed number of proxy process slots shared by the
     * whole game, so only one space runs the game at a time.
     */
    suspend fun stopOtherSpaces(keepSpaceId: Int)

    /** Stops the guest processes of [spaceId]; its saved data is untouched. */
    suspend fun stopSpace(spaceId: Int)

    /**
     * Lists spaces sorted by id. Returns `null` when the user service cannot
     * be read; a successful list always contains the default space 0.
     */
    suspend fun listSpaces(): List<SpaceInfo>?

    suspend fun spaceExists(spaceId: Int): Boolean

    suspend fun createSpace(): CreateSpaceResult

    suspend fun deleteSpace(spaceId: Int): DeleteSpaceResult

    /**
     * Copies the data of [sourceId] over [targetId], stopping the target's
     * guest processes first. Progress is reported cumulatively.
     */
    suspend fun copySpaceData(
        sourceId: Int,
        targetId: Int,
        onProgress: (CopyProgress) -> Unit
    ): CopyResult

    /** Reads the launcher-owned play time record; null when none exists or it cannot be read. */
    suspend fun readPlayStats(): PlayStats?
}
