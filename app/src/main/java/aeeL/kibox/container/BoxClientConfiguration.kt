package aeeL.kibox.container

import java.io.File
import top.niunaijun.blackbox.app.configuration.ClientConfiguration

/**
 * One guest, no settings screen. Everything the container asks about is left at
 * the engine default: daemon on, flag-secure untouched, installs handled by the
 * launcher itself.
 */
class BoxClientConfiguration(private val hostPackage: String) : ClientConfiguration() {

    override fun getHostPackageName(): String = hostPackage

    override fun requestInstallPackage(file: File, userId: Int): Boolean = false
}
