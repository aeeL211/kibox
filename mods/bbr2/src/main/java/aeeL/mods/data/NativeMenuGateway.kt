package aeeL.mods.data

import aeeL.mods.domain.MenuGateway
import aeeL.mods.natives.isGameLibraryLoaded as nativeIsGameLibraryLoaded
import aeeL.mods.natives.loadFeatureList as nativeLoadFeatureList
import aeeL.mods.natives.loadIcon as nativeLoadIcon
import aeeL.mods.natives.loadIconSource as nativeLoadIconSource
import aeeL.mods.natives.loadSettingsList as nativeLoadSettingsList
import aeeL.mods.util.Log

/**
 * [MenuGateway] backed by `libbbr2mod.so`. A call can throw while the game is
 * shutting down; a failed call is logged and treated as rejected, so a dead
 * queue never breaks the menu.
 */
class NativeMenuGateway : MenuGateway {

    override fun isGameLibraryLoaded(): Boolean =
        call("Library state", false) { nativeIsGameLibraryLoaded() }

    override fun loadIcon(): String? = call("Icon", null) { nativeLoadIcon() }

    override fun loadIconSource(): String? = call("Icon source", null) { nativeLoadIconSource() }

    override fun loadFeatureList(): Array<String>? =
        call("Feature list", null) { nativeLoadFeatureList() }

    override fun loadSettingsList(): Array<String>? =
        call("Settings list", null) { nativeLoadSettingsList() }

    private inline fun <T> call(what: String, fallback: T, block: () -> T): T = try {
        block()
    } catch (t: Throwable) {
        Log.d(TAG, "$what call failed", t)
        fallback
    }

    private companion object {
        const val TAG = "MenuGateway"
    }
}
