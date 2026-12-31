package aeeL.swl.game

import android.app.Application
import android.content.Context

/**
 * Everything the launcher needs to know about the guest game. The container,
 * the state machine and the screen only talk to this interface, so another
 * game is a new implementation plus one line in [Game].
 */
interface GuestGame {

    /** Package name of the game as installed from the store. */
    val packageName: String

    /** Shown on the launcher screen and in status messages. */
    val displayName: String

    /** Starts this game's mods inside the cloned game process. */
    fun startMods(host: Context, guest: Application)
}
