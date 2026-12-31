package aeeL.mods.util

import aeeL.mods.BuildConfig
import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Entry point for every log line. Debug builds also write logcat; release
 * builds only write the file.
 *
 * Normal lines are formatted on the caller thread and queued for the writer
 * thread, so the main thread never touches a file. A fatal line and a crash
 * write synchronously and flush before the process dies.
 */
object Log {

    const val TAG_APP = "App"
    private const val TAG_CRASH = "CRASH"

    private val crashTaken = AtomicBoolean()

    @Volatile
    private var engine: LogEngine? = null

    @Volatile
    private var nativeLoaded = false

    /** Called once from the earliest entry point. Safe to call again. */
    @Synchronized
    @JvmStatic
    fun init(context: Context?) {
        if (engine != null || context == null) {
            return
        }
        val app = context.applicationContext
        engine = LogEngine(app ?: context)
        if (nativeLoaded) {
            engine?.initNative()
        }
    }

    /** Called after System.loadLibrary("boku") so native appends to the same file. */
    @JvmStatic
    fun onNativeLoaded() {
        nativeLoaded = true
        engine?.initNative()
    }

    @JvmStatic
    fun activePath(): String? = engine?.activePath()

    @JvmStatic
    fun v(tag: String?, message: String?) {
        write('V', tag, message, null)
    }

    @JvmStatic
    fun v(tag: String?, message: String?, throwable: Throwable?) {
        write('V', tag, message, throwable)
    }

    @JvmStatic
    fun d(tag: String?, message: String?) {
        write('D', tag, message, null)
    }

    @JvmStatic
    fun d(tag: String?, message: String?, throwable: Throwable?) {
        write('D', tag, message, throwable)
    }

    @JvmStatic
    fun i(tag: String?, message: String?) {
        write('I', tag, message, null)
    }

    @JvmStatic
    fun i(tag: String?, message: String?, throwable: Throwable?) {
        write('I', tag, message, throwable)
    }

    @JvmStatic
    fun w(tag: String?, message: String?) {
        write('W', tag, message, null)
    }

    @JvmStatic
    fun w(tag: String?, message: String?, throwable: Throwable?) {
        write('W', tag, message, throwable)
    }

    @JvmStatic
    fun e(tag: String?, message: String?) {
        write('E', tag, message, null)
    }

    @JvmStatic
    fun e(tag: String?, message: String?, throwable: Throwable?) {
        write('E', tag, message, throwable)
    }

    /** Fatal, but the process keeps running. Writes and flushes before returning. */
    @JvmStatic
    fun f(tag: String?, message: String?) {
        writeSync('F', tag, message, null)
    }

    @JvmStatic
    fun f(tag: String?, message: String?, throwable: Throwable?) {
        writeSync('F', tag, message, throwable)
    }

    /** One crash per process. Returns false when another thread already claimed it. */
    @JvmStatic
    fun crash(thread: Thread?, throwable: Throwable?): Boolean {
        if (!crashTaken.compareAndSet(false, true)) {
            return false
        }
        val current = engine
        if (current == null) {
            logcat('F', TAG_CRASH, throwable?.toString() ?: "Unknown")
            return true
        }
        try {
            current.writeCrash(thread, throwable)
        } catch (ignored: Throwable) {
            // The caller still has to chain to the previous handler.
        }
        return true
    }

    private fun write(level: Char, tag: String?, message: String?, throwable: Throwable?) {
        val safeTag = if (tag.isNullOrEmpty()) TAG_APP else tag
        logcat(level, safeTag, describe(message, throwable))
        engine?.log(level, safeTag, message, throwable, false)
    }

    private fun writeSync(level: Char, tag: String?, message: String?, throwable: Throwable?) {
        val safeTag = if (tag.isNullOrEmpty()) TAG_APP else tag
        logcat(level, safeTag, describe(message, throwable))
        engine?.log(level, safeTag, message, throwable, true)
    }

    private fun describe(message: String?, throwable: Throwable?): String {
        if (throwable == null) {
            return message ?: ""
        }
        return if (message.isNullOrEmpty()) throwable.toString() else "$message: $throwable"
    }

    private fun logcat(level: Char, tag: String, message: String) {
        if (!BuildConfig.DEBUG) {
            return
        }
        val priority = when (level) {
            'V' -> android.util.Log.VERBOSE
            'D' -> android.util.Log.DEBUG
            'W' -> android.util.Log.WARN
            'E' -> android.util.Log.ERROR
            'F' -> android.util.Log.ASSERT
            else -> android.util.Log.INFO
        }
        android.util.Log.println(priority, tag, message)
    }
}
