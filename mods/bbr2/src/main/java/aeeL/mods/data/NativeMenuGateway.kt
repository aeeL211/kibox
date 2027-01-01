package aeeL.mods.data

import aeeL.mods.domain.MenuGateway
import aeeL.mods.natives.copyPlayerAvatar as nativeCopyPlayerAvatar
import aeeL.mods.natives.copyPlayerSkin as nativeCopyPlayerSkin
import aeeL.mods.natives.disbandRoom as nativeDisbandRoom
import aeeL.mods.natives.explosionAura as nativeExplosionAura
import aeeL.mods.natives.followPlayer as nativeFollowPlayer
import aeeL.mods.natives.isGameLibraryLoaded as nativeIsGameLibraryLoaded
import aeeL.mods.natives.kickPlayer as nativeKickPlayer
import aeeL.mods.natives.loadFeatureList as nativeLoadFeatureList
import aeeL.mods.natives.loadIcon as nativeLoadIcon
import aeeL.mods.natives.loadIconSource as nativeLoadIconSource
import aeeL.mods.natives.loadPlayerList as nativeLoadPlayerList
import aeeL.mods.natives.loadPlayerPosition as nativeLoadPlayerPosition
import aeeL.mods.natives.loadSettingsList as nativeLoadSettingsList
import aeeL.mods.natives.stopExplosionAura as nativeStopExplosionAura
import aeeL.mods.natives.stopFollowPlayer as nativeStopFollowPlayer
import aeeL.mods.natives.takeoverHost as nativeTakeoverHost
import aeeL.mods.natives.visitPlayer as nativeVisitPlayer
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

    /** Native returns the same String instance while the room list is unchanged. */
    override fun loadPlayerList(): String = call("Player list", "") { nativeLoadPlayerList() }

    override fun loadPlayerPosition(): String? =
        call("Player position", null) { nativeLoadPlayerPosition() }

    override fun kickPlayer(key: String, name: String, permanent: Boolean): Boolean =
        call("Kick", false) { nativeKickPlayer(key, name, permanent) }

    override fun takeoverHost(name: String): Boolean =
        call("Takeover", false) { nativeTakeoverHost(name) }

    override fun disbandRoom(): Boolean = call("Disband", false) { nativeDisbandRoom() }

    override fun copyPlayerSkin(key: String, name: String): Boolean =
        call("Copy skin", false) { nativeCopyPlayerSkin(key, name) }

    override fun copyPlayerAvatar(key: String, name: String): Boolean =
        call("Copy portrait", false) { nativeCopyPlayerAvatar(key, name) }

    override fun visitPlayer(key: String, name: String): Boolean =
        call("Visit", false) { nativeVisitPlayer(key, name) }

    override fun followPlayer(key: String, name: String): Boolean =
        call("Follow", false) { nativeFollowPlayer(key, name) }

    override fun stopFollowPlayer(): Boolean =
        call("Follow stop", false) { nativeStopFollowPlayer() }

    override fun explosionAura(key: String, name: String, heavy: Boolean): Boolean =
        call("Aura", false) { nativeExplosionAura(key, name, heavy) }

    override fun stopExplosionAura(): Boolean =
        call("Aura stop", false) { nativeStopExplosionAura() }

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
