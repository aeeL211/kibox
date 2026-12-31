package aeeL.mods

import aeeL.mods.data.CrashHandler
import aeeL.mods.util.Log
import android.app.Application
import android.content.Context

/**
 * Loads the native library and starts the menu in the game process. The
 * container attaches the menu to the game's own window, so no overlay
 * permission is needed.
 */
class Bootstrap private constructor() {

    companion object {
        init {
            // Must match the CMake target and the name the target table is bound to.
            System.loadLibrary("boku")
            // The library also carries the container engine, whose JNI_OnLoad runs
            // on load. The menu starts only here, in the process that shows it.
            nativeStart()
            // Native appends to the file Java opened, and installs the crash
            // handler before ShadowHook replaces the signal handlers.
            Log.onNativeLoaded()
        }

        private var containerWindow: MenuWindow? = null

        /**
         * Container mode. The game runs inside the box, so there is no service to
         * start: the menu window belongs to the guest process and is attached to
         * the game activity when it resumes.
         */
        @JvmStatic
        fun startInContainer(host: Context?, guest: Application?) {
            if (host == null || guest == null || containerWindow != null) {
                return
            }
            Log.init(host)
            CrashHandler.install(host)
            val window = MenuWindow(guest, host)
            containerWindow = window
            window.open()
            Log.i(Log.TAG_APP, "Menu started in container")
        }
    }
}

/** Starts the menu native side; implemented in `libboku.so` (`menu/setup.cpp`). */
private external fun nativeStart()
