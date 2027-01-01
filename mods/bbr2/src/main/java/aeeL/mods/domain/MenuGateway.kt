package aeeL.mods.domain

/**
 * Everything the menu needs from the game process. The native side prepares
 * copies on the game thread, so these calls never touch game objects directly.
 */
interface MenuGateway {
    fun isGameLibraryLoaded(): Boolean
    fun loadIcon(): String?
    fun loadIconSource(): String?
    fun loadFeatureList(): Array<String>?
    fun loadSettingsList(): Array<String>?
}
