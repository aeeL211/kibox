package aeeL.mods.util

import java.io.File
import java.io.IOException

/** Keeps the active file under the size limit and three files in total. */
internal object LogRotator {

    const val MAX_FILES = 3
    const val MAX_BYTES = 5L * 1024L * 1024L

    fun active(directory: File, name: String): File = File(directory, name)

    /**
     * Moves the active file to .1 and the old .1 to .2. The caller closes its
     * stream before this runs and opens a new active file after it.
     */
    @Throws(IOException::class)
    fun rotate(directory: File, name: String) {
        val active = active(directory, name)
        val first = File(directory, name + ".1")
        val second = File(directory, name + ".2")

        if (second.exists() && !second.delete()) {
            throw IOException("cannot delete $second")
        }
        if (first.exists() && !first.renameTo(second)) {
            throw IOException("cannot move $first to $second")
        }
        if (active.exists() && !active.renameTo(first)) {
            throw IOException("cannot move $active to $first")
        }
    }
}
