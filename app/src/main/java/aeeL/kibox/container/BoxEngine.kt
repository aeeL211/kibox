package aeeL.kibox.container

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * The container operations the host performs. Kept as an interface so the
 * backend can be tested on the JVM without a device or a running engine.
 * Every space is a BlackBox user id; space 0 is the default, legacy layout.
 */
interface BoxEngine {

    /** True when [packageName] is installed on the device itself. */
    fun isGameInstalled(packageName: String): Boolean

    /** True when [spaceId] has a clone of [packageName] installed (any version). */
    suspend fun isCloneInstalled(packageName: String, spaceId: Int): Boolean

    /**
     * True when [spaceId] has no clone of [packageName], or its clone is a
     * different version or APK path than the device's installed original.
     * A clone that exists while the device original is gone is still usable.
     */
    suspend fun cloneNeedsUpdate(packageName: String, spaceId: Int): Boolean

    /** One install attempt for [spaceId]. Failures are reported as `false`. */
    suspend fun install(packageName: String, spaceId: Int): Boolean

    /** One launch attempt for [spaceId]. Failures are reported as `false`. */
    suspend fun launch(packageName: String, spaceId: Int): Boolean

    /** True when [packageName] has an active guest task in [spaceId]. */
    suspend fun isRunning(packageName: String, spaceId: Int): Boolean

    /**
     * Stops the guest processes of every known [packages] entry and space,
     * except [keepPackage] in [keepSpaceId]. The container has a fixed number
     * of proxy process slots shared by all games and spaces, so only one
     * guest runs at a time.
     */
    suspend fun stopOtherGuests(
        packages: Collection<String>,
        keepPackage: String,
        keepSpaceId: Int
    )

    /** Stops the guest processes of [packageName] in [spaceId]; data is untouched. */
    suspend fun stopPackage(packageName: String, spaceId: Int)

    /**
     * Lists spaces sorted by id. Returns `null` when the user service cannot
     * be read; a successful list always contains the default space 0.
     */
    suspend fun listSpaces(): List<SpaceInfo>?

    suspend fun spaceExists(spaceId: Int): Boolean

    suspend fun createSpace(): CreateSpaceResult

    suspend fun deleteSpace(spaceId: Int): DeleteSpaceResult

    /**
     * Copies the data of [packageName] from [sourceId] over [targetId],
     * stopping the target's guest processes first. Progress is reported
     * cumulatively.
     */
    suspend fun copySpaceData(
        packageName: String,
        sourceId: Int,
        targetId: Int,
        onProgress: (CopyProgress) -> Unit
    ): CopyResult

    /**
     * Writes [packageName]'s data in [spaceId] to a ZIP archive on [output].
     * Host-owned trees are excluded.
     */
    suspend fun exportSpaceData(
        packageName: String,
        spaceId: Int,
        output: OutputStream
    ): SpaceArchiveResult

    /**
     * Replaces [packageName]'s data in [spaceId] from a ZIP written by
     * [exportSpaceData]. The target process is stopped first; failures restore
     * the previous data.
     */
    suspend fun importSpaceData(
        packageName: String,
        spaceId: Int,
        input: InputStream
    ): SpaceArchiveResult

    /** Installs a component APK from [apk] into [spaceId] for [packageName]. */
    suspend fun installComponentApk(apk: File, packageName: String, spaceId: Int): Boolean

    /** Returns the installed version name of [packageName] in [spaceId], or null. */
    suspend fun componentVersionName(packageName: String, spaceId: Int): String?

    /** Removes [packageName] from [spaceId] only; other spaces keep their copy. */
    suspend fun uninstallComponent(packageName: String, spaceId: Int): Boolean

    /**
     * Starts the exported activity [className] of [packageName] in [spaceId].
     * When [data] is set the intent views that URI. Failures are `false`.
     */
    suspend fun startComponentActivity(
        packageName: String,
        className: String,
        data: String?,
        spaceId: Int,
    ): Boolean
}
