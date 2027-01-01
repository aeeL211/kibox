package aeeL.kibox.mods

import java.io.File

internal const val OLD_PACKAGE_RETENTION_MS = 2L * 24 * 60 * 60 * 1000

/**
 * Deletes cached `<id>-<versionCode>.<extension>` archives older than
 * [activeVersion] from [dirs] once the active package has been installed for
 * more than two days. The active version's archive and any newer archive stay.
 */
internal fun pruneOldArchives(
    dirs: List<File>,
    id: String,
    extension: String,
    activeVersion: Long,
    installedAt: Long,
    now: Long = System.currentTimeMillis(),
) {
    if (installedAt <= 0L || now - installedAt <= OLD_PACKAGE_RETENTION_MS) {
        return
    }
    val prefix = "$id-"
    val suffix = ".$extension"
    for (dir in dirs) {
        dir.listFiles()?.forEach { file ->
            val name = file.name
            if (!file.isFile || !name.startsWith(prefix) || !name.endsWith(suffix)) {
                return@forEach
            }
            val version = name.substring(prefix.length, name.length - suffix.length)
                .toLongOrNull()
            if (version != null && version < activeVersion) {
                file.delete()
            }
        }
    }
}
