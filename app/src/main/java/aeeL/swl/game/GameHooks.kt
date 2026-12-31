package aeeL.swl.game

import aeeL.swl.container.PlaySession
import android.app.Application
import android.util.Log
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback

/**
 * Starts the current game's mods once its application exists inside the box.
 * Every host process creates its own [BlackBoxCore], so the callback is added
 * from [aeeL.swl.App.onCreate] and reaches the process that runs the guest.
 */
object GameHooks {

    private const val TAG = "GameHooks"

    fun install(game: GuestGame = Game.current) {
        try {
            BlackBoxCore.get().addAppLifecycleCallback(object : AppLifecycleCallback() {
                override fun afterApplicationOnCreate(
                    packageName: String?,
                    processName: String?,
                    application: Application?,
                    userId: Int
                ) {
                    if (packageName != game.packageName || application == null) {
                        return
                    }
                    val host = BlackBoxCore.getContext() ?: return
                    try {
                        PlaySession.install(host, application)
                    } catch (t: Throwable) {
                        Log.e(TAG, "Play session install failed: $t")
                    }
                    try {
                        game.startMods(host, application)
                    } catch (t: Throwable) {
                        Log.e(TAG, "Mod start failed: $t")
                    }
                }
            })
        } catch (t: Throwable) {
            Log.e(TAG, "Callback registration failed: $t")
        }
    }
}
