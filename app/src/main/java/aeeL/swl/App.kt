package aeeL.swl

import aeeL.swl.container.BoxClientConfiguration
import aeeL.swl.game.GameHooks
import android.app.Application
import android.content.Context
import top.niunaijun.blackbox.BlackBoxCore

/**
 * Host application. It hands the container its configuration before the first
 * activity exists, then starts the engine and registers the mod callback.
 *
 * Failures are not swallowed: if the container cannot attach, the launcher has
 * nothing to show, and a real crash is easier to diagnose than a dead button.
 */
class App : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)

        BlackBoxCore.get().closeCodeInit()
        BlackBoxCore.get().onBeforeMainApplicationAttach(this, base)
        BlackBoxCore.get().doAttachBaseContext(base, BoxClientConfiguration(base.packageName))
        BlackBoxCore.get().onAfterMainApplicationAttach(this, base)
    }

    override fun onCreate() {
        super.onCreate()
        BlackBoxCore.get().doCreate()
        GameHooks.install()
    }
}
