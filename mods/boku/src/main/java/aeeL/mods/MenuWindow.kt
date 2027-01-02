package aeeL.mods

import aeeL.mods.ui.Menu
import aeeL.mods.util.Log
import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle

/**
 * Owns one menu window and puts it inside the game's activity while that
 * activity is on screen. The menu is part of the game window, so it needs no
 * overlay permission and is hidden with the game.
 */
class MenuWindow(private val application: Application, context: Context) :
    Application.ActivityLifecycleCallbacks {

    private val menu = Menu(context)

    private var hostActivity: Activity? = null
    private var shown = false

    fun open() {
        application.registerActivityLifecycleCallbacks(this)
    }

    fun close() {
        // The callback holds this window, so it must be removed before the menu
        // window is released.
        application.unregisterActivityLifecycleCallbacks(this)
        menu.closeDialogs()
        menu.destroy()
    }

    override fun onActivityResumed(activity: Activity) {
        logOrientation(activity)
        try {
            if (hostActivity !== activity) {
                menu.detachFromActivity()
                hostActivity = activity
            }
            if (!menu.attachToActivity(activity)) {
                return
            }
            if (!shown) {
                menu.show()
                shown = true
            }
        } catch (t: Throwable) {
            // A broken attach must not take the game down with it.
            Log.e(TAG, "Menu attach failed", t)
        }
    }

    override fun onActivityPaused(activity: Activity) {
        if (hostActivity !== activity) {
            return
        }
        // Dialog windows belong to this activity, so they must not outlive it.
        menu.closeDialogs()
        // Remove the in-window menu and floating icon while the game is in the
        // background so neither stays visible in the recents snapshot.
        menu.detachFromActivity()
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (hostActivity !== activity) {
            return
        }
        menu.closeDialogs()
        menu.detachFromActivity()
        hostActivity = null
    }

    /**
     * Rotation differs between the launcher and the game on some devices. One
     * line per resume tells which orientation the game asks for and which one
     * the display really uses.
     */
    @Suppress("DEPRECATION")
    private fun logOrientation(activity: Activity) {
        try {
            val rotation = activity.windowManager.defaultDisplay.rotation
            Log.i(
                TAG,
                "Game resumed: requested=${activity.requestedOrientation}" +
                    " config=${activity.resources.configuration.orientation}" +
                    " rotation=$rotation"
            )
        } catch (t: Throwable) {
            Log.d(TAG, "Orientation log failed", t)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
    }

    override fun onActivityStarted(activity: Activity) {
    }

    override fun onActivityStopped(activity: Activity) {
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
    }

    private companion object {
        val TAG = Log.TAG_APP
    }
}
