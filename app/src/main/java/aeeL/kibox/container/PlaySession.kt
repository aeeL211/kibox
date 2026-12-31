package aeeL.kibox.container

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Wires the guest application's activity lifecycle to a [PlayTimeTracker] for
 * one `(game, space)` record and checkpoints an active session every
 * [FLUSH_INTERVAL_MS]. Only a resumed guest activity counts; a live background
 * process, the launcher screen and a paused game do not. Each guest process
 * runs one game in one space, so the record is fixed for the process lifetime.
 */
object PlaySession {
    const val FLUSH_INTERVAL_MS = 30_000L
    private const val TAG = "PlaySession"

    @Volatile
    private var installed = false

    fun install(host: Context, application: Application, gameId: String, spaceId: Int) {
        synchronized(this) {
            if (installed) {
                return
            }
            installed = true
            val tracker = PlayTimeTracker(
                PlayStatsStore.forGameSpace(host, gameId, spaceId),
                SystemClock::elapsedRealtime,
                System::currentTimeMillis
            )
            val resumed = Collections.newSetFromMap(IdentityHashMap<Activity, Boolean>())
            application.registerActivityLifecycleCallbacks(
                object : Application.ActivityLifecycleCallbacks {
                    override fun onActivityResumed(activity: Activity) {
                        if (resumed.add(activity) && resumed.size == 1) {
                            tracker.onResumed()
                        }
                    }

                    override fun onActivityPaused(activity: Activity) {
                        stopTracking(activity)
                    }

                    override fun onActivityDestroyed(activity: Activity) {
                        stopTracking(activity)
                    }

                    override fun onActivityCreated(activity: Activity, state: Bundle?) {
                    }

                    override fun onActivityStarted(activity: Activity) {
                    }

                    override fun onActivityStopped(activity: Activity) {
                    }

                    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {
                    }

                    private fun stopTracking(activity: Activity) {
                        if (resumed.remove(activity) && resumed.isEmpty()) {
                            tracker.onPaused()
                        }
                    }
                }
            )
            val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "playtime-flush").apply { isDaemon = true }
            }
            scheduler.scheduleAtFixedRate({
                try {
                    tracker.flush()
                } catch (t: Throwable) {
                    Log.w(TAG, "Play time flush failed", t)
                }
            }, FLUSH_INTERVAL_MS, FLUSH_INTERVAL_MS, TimeUnit.MILLISECONDS)
        }
    }
}
