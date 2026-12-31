package aeeL.mods.data

import aeeL.mods.util.Log
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.lang.Thread.UncaughtExceptionHandler

/**
 * Writes the crash block into the shared log, shows the toast, then chains to
 * the handler installed before this one.
 */
object CrashHandler {

    private const val TOAST_SHOW_MS = 2000L
    private const val WAIT_MAX_MS = 2500L

    // Written under the install lock and read from the crashing thread.
    @Volatile
    private var previous: UncaughtExceptionHandler? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var handling = false

    /** Runs more than once, so it must not chain to its own handler. */
    @JvmStatic
    fun install(context: Context?) {
        synchronized(this) {
            if (context == null) {
                return
            }
            val app = context.applicationContext
            appContext = app ?: context
            val current = Thread.getDefaultUncaughtExceptionHandler()
            if (current !is CrashCatcher) {
                previous = current
            }
            Thread.setDefaultUncaughtExceptionHandler(CrashCatcher())
        }
    }

    private class CrashCatcher : UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            // A crash inside crash handling goes straight to the previous
            // handler; the log already holds the first block.
            if (handling) {
                forward(thread, throwable)
                return
            }
            handling = true
            try {
                if (Log.crash(thread, throwable)) {
                    val viewer = showToast()
                    if (viewer != null) {
                        try {
                            viewer.join(WAIT_MAX_MS)
                        } catch (error: InterruptedException) {
                            Thread.currentThread().interrupt()
                        }
                    }
                }
            } catch (ignored: Throwable) {
                // The previous handler still has to run.
            } finally {
                forward(thread, throwable)
            }
        }
    }

    private fun forward(thread: Thread, throwable: Throwable) {
        val target = previous
        if (target != null) {
            target.uncaughtException(thread, throwable)
            return
        }
        android.os.Process.killProcess(android.os.Process.myPid())
        System.exit(10)
    }

    /**
     * A toast needs a Looper, and the crashed thread cannot provide one, so the
     * toast runs on a helper thread with its own Looper.
     */
    private fun showToast(): Thread? {
        val context = appContext ?: return null
        val message = message()
        val thread = Thread({
            try {
                Looper.prepare()
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                val looper = Looper.myLooper()!!
                Handler(looper).postDelayed({
                    looper.quit()
                }, TOAST_SHOW_MS)
                Looper.loop()
            } catch (ignored: Throwable) {
                // The crash path must not fail because the toast failed.
            }
        }, "CrashToast")
        thread.start()
        return thread
    }

    private fun message(): String {
        val path: String? = Log.activePath()
        if (path == null || path.isEmpty()) {
            return "Game berhenti karena kesalahan. Mod gagal menyimpan log."
        }
        val index = path.indexOf("/Android/")
        val shown = if (index == -1) path else path.substring(index + 1)
        return "Game berhenti karena kesalahan. Log tersimpan di:\n" + shown
    }
}
