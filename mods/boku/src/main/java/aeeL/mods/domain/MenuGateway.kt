package aeeL.mods.domain

/**
 * Everything the menu needs from the game process. The native side prepares
 * copies on the game thread, so these calls never touch IL2CPP objects.
 */
interface MenuGateway {
    fun isGameLibraryLoaded(): Boolean
    fun loadIcon(): String?
    fun loadIconSource(): String?
    fun loadFeatureList(): Array<String>?
    fun loadSettingsList(): Array<String>?
    fun loadPlayerList(): String
    fun loadPlayerPosition(): String?

    fun kickPlayer(key: String, name: String, permanent: Boolean): Boolean
    fun takeoverHost(name: String): Boolean
    fun disbandRoom(): Boolean
    fun copyPlayerSkin(key: String, name: String): Boolean
    fun copyPlayerAvatar(key: String, name: String): Boolean
    fun visitPlayer(key: String, name: String): Boolean
    fun followPlayer(key: String, name: String): Boolean
    fun stopFollowPlayer(): Boolean
    fun explosionAura(key: String, name: String, heavy: Boolean): Boolean
    fun stopExplosionAura(): Boolean
}
