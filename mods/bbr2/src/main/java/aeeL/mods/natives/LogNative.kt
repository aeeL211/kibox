@file:JvmName("LogNative")

package aeeL.mods.natives

/**
 * Native side of the shared log file. Kotlin passes the path and the header
 * fields; native appends to the same file with O_APPEND.
 */
external fun init(path: String, headerPrefix: String, headerSuffix: String, debug: Boolean)

/** Closes the native fd before the log is renamed. */
external fun closeForRotation()

/** Opens the new active file after the rename. */
external fun reopen(path: String)

/** Debug builds only: 1 SIGSEGV, 2 abort, 3 SIGFPE. */
external fun debugCrash(type: Int)
