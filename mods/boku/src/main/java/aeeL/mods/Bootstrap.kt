package aeeL.mods

import aeeL.kibox.mods.ModContext
import aeeL.kibox.mods.ModEntry
import aeeL.mods.data.CrashHandler
import aeeL.mods.ui.Theme
import aeeL.mods.util.Log

/**
 * Entry class of the downloadable boku mod. The host verifies and extracts the
 * package, then instantiates this class through DexClassLoader inside the
 * guest process. The native library is loaded from the package directory.
 */
class Bootstrap : ModEntry {
    override fun start(ctx: ModContext) {
        System.load(ctx.nativeLibraryPath)
        nativeStart()
        Log.init(ctx.hostContext)
        Log.onNativeLoaded()
        CrashHandler.install(ctx.hostContext)
        Theme.setAssetDirectory(ctx.assetsDir)
        val window = MenuWindow(ctx.guestApplication, ctx.hostContext)
        window.open()
        Log.i(Log.TAG_APP, "Menu started from mod package")
    }
}

/** Starts the menu native side; implemented in `libbokumod.so` (`menu/setup.cpp`). */
private external fun nativeStart()
