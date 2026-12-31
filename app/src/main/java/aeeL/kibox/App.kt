package aeeL.kibox

import aeeL.kibox.backend.RealKiboxBackend
import aeeL.kibox.container.BoxClientConfiguration
import aeeL.kibox.game.GameHooks
import aeeL.kibox.ui.KiboxBackend
import aeeL.kibox.ui.KiboxHost
import android.app.Application
import android.content.Context
import top.niunaijun.blackbox.BlackBoxCore

/**
 * Host application. It hands the container its configuration before the first
 * activity exists, starts the engine, registers the play-time callback, and
 * exposes the process-wide backend to the launcher UI.
 *
 * Failures in attaching the container are not swallowed: if it cannot attach,
 * the launcher has nothing to show, and a real crash is easier to diagnose
 * than a dead button.
 */
class App : Application(), KiboxHost {

    override val kiboxBackend: KiboxBackend by lazy { RealKiboxBackend(this) }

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
