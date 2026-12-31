package aeeL.kibox.game

import aeeL.kibox.container.PlaySession
import aeeL.kibox.mods.ModHost
import android.app.Application
import android.util.Log
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback

/**
 * Runs host-side hooks once a cloned game's application exists inside the box.
 * Every process creates its own [BlackBoxCore], so the callback is added from
 * [aeeL.kibox.App.onCreate] and reaches the process that runs the guest.
 *
 * The callback is driven by package name and user id, never by a single
 * "current" game, so every game in [GameCatalog] is covered at once.
 */
object GameHooks {

    private const val TAG = "GameHooks"

    fun install() {
        try {
            BlackBoxCore.get().addAppLifecycleCallback(object : AppLifecycleCallback() {
                override fun afterApplicationOnCreate(
                    packageName: String?,
                    processName: String?,
                    application: Application?,
                    userId: Int
                ) {
                    val game = GameCatalog.byPackage(packageName ?: return) ?: return
                    if (application == null) {
                        return
                    }
                    val host = BlackBoxCore.getContext() ?: return
                    try {
                        PlaySession.install(host, application, game.id, userId)
                    } catch (t: Throwable) {
                        Log.e(TAG, "Play session install failed for ${game.id}: $t")
                    }
                    try {
                        ModHost.startForGame(host, application, game, userId)
                    } catch (t: Throwable) {
                        Log.e(TAG, "Mod start failed for ${game.id}: $t")
                    }
                }
            })
        } catch (t: Throwable) {
            Log.e(TAG, "Callback registration failed: $t")
        }
    }
}
