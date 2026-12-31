package aeeL.swl.game

import aeeL.mods.Bootstrap
import android.app.Application
import android.content.Context

/** Stick War: Legacy and the SWL mod built into this APK. */
object StickWarLegacy : GuestGame {

    override val packageName = "com.maxgames.stickwarlegacy"
    override val displayName = "Stick War: Legacy"

    override fun startMods(host: Context, guest: Application) {
        Bootstrap.startInContainer(host, guest)
    }
}
