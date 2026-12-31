package aeeL.mods

import android.app.Application
import android.content.Context
import android.util.Log
import java.io.File

/**
 * Loads the single native library and starts the SWL hooks in the game
 * process. Every hook is installed automatically; there is no in-game UI.
 */
class Bootstrap private constructor() {

    companion object {
        private const val TAG = "SWL"
        private const val SETTINGS_FILE = "mod_settings.txt"

        init {
            // Must match the CMake target and the exported nativeStart symbol.
            System.loadLibrary("swl")
        }

        /** Container mode: start once inside the guest process that runs the game. */
        @JvmStatic
        fun startInContainer(host: Context?, guest: Application?) {
            if (host == null || guest == null) {
                return
            }
            val settingsPath = File(host.filesDir, SETTINGS_FILE).absolutePath
            Log.i(TAG, "SWL hooks started")
            nativeStart(settingsPath)
        }
    }
}

/** Starts the native hook worker; implemented in `libswl.so` (`swl/main.cpp`). */
private external fun nativeStart(settingsPath: String)
