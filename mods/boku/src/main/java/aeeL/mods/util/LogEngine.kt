package aeeL.mods.util

import aeeL.mods.BuildConfig
import aeeL.mods.natives.closeForRotation
import aeeL.mods.natives.init as logNativeInit
import aeeL.mods.natives.reopen
import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Owns the Java writer thread, the file stream, rotation, and the native fd
 * hand-off. One instance lives for the whole process.
 *
 * The writer thread is the only Java thread that touches the stream outside
 * a crash, so the main thread never writes a file. The kernel appends native
 * writes with O_APPEND, ordered only by write() time.
 */
internal class LogEngine(context: Context) {

    private val context: Context = context.applicationContext ?: context
    private val debug = BuildConfig.DEBUG
    private val directory = chooseDirectory(this.context)
    private val active = LogRotator.active(directory, FILE)
    private val headerPrefix: String
    private val headerSuffix: String
    private val header: String
    private val queue: BlockingQueue<Entry> = ArrayBlockingQueue(QUEUE_LIMIT)
    private val fileLock = Any()
    private val dedup = LogDedup()
    private val dropped = AtomicInteger()
    private val writer: Thread

    @Volatile
    private var running = true

    @Volatile
    private var nativeReady = false

    private var stream: FileOutputStream? = null
    private var bytes = 0L

    init {
        LogSession.chmodDirectory(directory.absolutePath)

        val version = version(this.context)
        val device = deviceName()
        val abi = LogSession.abi(Build.SUPPORTED_ABIS)
        val buildType = if (debug) "debug" else "release"
        val pid = Process.myPid()
        val api = Build.VERSION.SDK_INT

        val start = LogSession.begin(this.context, directory)
        headerPrefix = "▶ " + start.sessionId + " · "
        headerSuffix = " · v" + version + " · " + device + " API" + api + " " + abi +
            " · " + buildType + " · pid " + pid
        header = LogFormatter.dateHeader(headerPrefix, start.date, headerSuffix)

        writer = Thread({ run() }, "log-writer")
        writer.isDaemon = true
        startFile(start)
    }

    private fun startFile(session: LogSession.Start) {
        try {
            if (active.length() >= LogRotator.MAX_BYTES) {
                LogRotator.rotate(directory, FILE)
            }
            stream = FileOutputStream(active, true)
            bytes = active.length()
            LogSession.chmod(active.absolutePath)
            writeDirect(header)
            val reason = session.previousReason
            if (reason != null) {
                val message = if (reason.isEmpty()) {
                    "previous session ended without an exit record"
                } else {
                    "previous session ended abnormally (" + oneLine(reason) + ")"
                }
                writeDirect(LogFormatter.entry(timeNow(), 'W', "App", message))
            }
            LogSession.writeMarker(directory, session)
            writer.start()
        } catch (error: Throwable) {
            logcat("logger start failed", error)
            closeStream()
        }
    }

    fun initNative() {
        if (nativeReady || !running) {
            return
        }
        try {
            logNativeInit(active.absolutePath, headerPrefix, headerSuffix, debug)
            nativeReady = true
        } catch (error: Throwable) {
            logcat("native logger init failed", error)
        }
    }

    fun log(level: Char, tag: String, message: String?, throwable: Throwable?, sync: Boolean) {
        val lines = lines(timeNow(), level, tag, message, throwable)
        val key = key(level, tag, message)
        if (sync) {
            flushSync(1000L)
            writeSync(lines)
            dedup.reset()
            return
        }
        if (!queue.offer(Entry(lines, key, level, tag))) {
            dropped.incrementAndGet()
        }
    }

    fun writeCrash(source: Thread?, throwable: Throwable?) {
        val origin = source ?: Thread.currentThread()
        val thread = safeThreadName(origin.name)
        val tree = LogFormatter.javaCrash(throwable, APP_PREFIX)
        val title = if (tree.isEmpty()) "Unknown" else tree.removeAt(0)
        val lines = ArrayList<String>(tree.size + 1)
        lines.add(LogFormatter.crashEntry(timeNow(), thread, LogRedactor.redact(title) ?: ""))
        for (line in tree) {
            lines.add(LogRedactor.redact(line) ?: "")
        }
        flushSync(1000L)
        writeSync(lines)
        dedup.reset()
    }

    fun flushSync(timeoutMs: Long) {
        if (Thread.currentThread() === writer || !running) {
            return
        }
        val latch = CountDownLatch(1)
        if (!queue.offer(Entry.forFlush(latch))) {
            return
        }
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    fun activePath(): String = active.absolutePath

    private fun run() {
        while (running) {
            val entry = try {
                queue.take()
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
            val flush = entry.flush
            if (flush != null) {
                writeRepeat(dedup.flush())
                flushStream()
                flush.countDown()
                continue
            }
            writeEntry(entry)
        }
    }

    private fun writeEntry(entry: Entry) {
        val lost = dropped.getAndSet(0)
        if (lost > 0) {
            writeLines(
                single(
                    LogFormatter.entry(
                        timeNow(),
                        'W',
                        "App",
                        "dropped $lost lines"
                    )
                )
            )
        }

        val result = dedup.before(entry.key, entry.level, entry.tag)
        val repeat = result.repeat
        if (repeat != null) {
            writeRepeat(repeat)
        }
        if (result.duplicate) {
            return
        }
        writeLines(entry.lines ?: return)
    }

    private fun writeRepeat(repeat: LogDedup.Repeat?) {
        if (repeat == null) {
            return
        }
        val message = "last message repeated x" + repeat.count
        writeLines(
            single(
                LogFormatter.entry(
                    timeNow(),
                    repeat.level,
                    repeat.tag ?: "App",
                    message
                )
            )
        )
    }

    /**
     * Appends every line with one write(). A crash block therefore lands in the
     * file without another thread splitting it, and the kernel keeps the native
     * O_APPEND writes between two Java blocks. Rotation and the flush for a
     * crash happen under the same lock, so a crash never flushes a closed fd.
     */
    private fun writeLines(lines: List<String>?, flush: Boolean = false) {
        if (lines.isNullOrEmpty()) {
            return
        }
        val out = StringBuilder(256 * lines.size)
        for (line in lines) {
            out.append(line).append('\n')
        }
        val data = out.toString().toByteArray(StandardCharsets.UTF_8)
        synchronized(fileLock) {
            if (stream == null) {
                openAppend()
            }
            val target = stream ?: return
            try {
                target.write(data)
                bytes += data.size
                if (flush) {
                    target.flush()
                    target.fd.sync()
                }
                if (bytes >= LogRotator.MAX_BYTES) {
                    rotateLocked()
                }
            } catch (error: Throwable) {
                logcat("write failed", error)
                closeStream()
            }
        }
    }

    private fun writeSync(lines: List<String>?) {
        writeLines(lines, true)
    }

    private fun rotateLocked() {
        try {
            if (nativeReady) {
                closeForRotation()
            }
        } catch (error: Throwable) {
            logcat("native close failed", error)
        }
        closeStream()
        try {
            LogRotator.rotate(directory, FILE)
        } catch (error: Throwable) {
            logcat("rotation failed", error)
        }
        openAppend()
        // The new active file starts with its own header. Native repeats the
        // header on a later date change, not right after this one.
        writeDirect(
            LogFormatter.dateHeader(
                headerPrefix,
                LogSession.date(System.currentTimeMillis()),
                headerSuffix
            )
        )
        try {
            if (nativeReady) {
                reopen(active.absolutePath)
            }
        } catch (error: Throwable) {
            logcat("native reopen failed", error)
        }
    }

    private fun openAppend() {
        try {
            stream = FileOutputStream(active, true)
            bytes = active.length()
            LogSession.chmod(active.absolutePath)
        } catch (error: Throwable) {
            stream = null
            logcat("open failed", error)
        }
    }

    private fun closeStream() {
        val current = stream ?: return
        try {
            current.close()
        } catch (ignored: Throwable) {
            // The next open appends; a failed close must not stop logging.
        }
        stream = null
    }

    private fun writeDirect(line: String) {
        val target = stream ?: return
        val data = (line + "\n").toByteArray(StandardCharsets.UTF_8)
        try {
            target.write(data)
            bytes += data.size
        } catch (error: Throwable) {
            logcat("header write failed", error)
        }
    }

    private fun flushStream() {
        synchronized(fileLock) {
            val target = stream ?: return
            try {
                target.flush()
                target.fd.sync()
            } catch (error: Throwable) {
                logcat("flush failed", error)
            }
        }
    }

    private fun lines(
        time: String,
        level: Char,
        tag: String,
        message: String?,
        throwable: Throwable?
    ): MutableList<String> {
        val safe = oneLine(LogRedactor.redact(message) ?: "")
        val out = ArrayList<String>()
        if (throwable == null) {
            out.add(LogFormatter.entry(time, level, tag, safe))
            return out
        }
        val tree = LogFormatter.javaCrash(throwable, APP_PREFIX)
        val title = if (tree.isEmpty()) "Unknown" else tree.removeAt(0)
        val head = if (safe.isEmpty()) title else "$safe: $title"
        out.add(LogFormatter.entry(time, level, tag, LogRedactor.redact(head) ?: ""))
        for (line in tree) {
            out.add(LogRedactor.redact(line) ?: "")
        }
        return out
    }

    private class Entry(
        val lines: List<String>?,
        val key: String,
        val level: Char,
        val tag: String,
        val flush: CountDownLatch? = null
    ) {
        companion object {
            fun forFlush(latch: CountDownLatch): Entry = Entry(null, "", 'I', "App", latch)
        }
    }

    private companion object {
        private const val DIRECTORY = "logs"
        private const val FILE = "boku.log"
        private const val APP_PREFIX = "aeeL.mods"
        private const val QUEUE_LIMIT = 8192

        private fun single(line: String): MutableList<String> {
            val out = ArrayList<String>(1)
            out.add(line)
            return out
        }

        private fun key(level: Char, tag: String, message: String?): String =
            level + "\u0000" + tag + "\u0000" + (message ?: "")

        private fun safeThreadName(name: String?): String {
            if (name.isNullOrEmpty()) {
                return "thread"
            }
            val clean = name.replace(Regex("[\\s\\]]+"), "-")
            return if (clean.length > 24) clean.substring(0, 24) else clean
        }

        private fun oneLine(text: String?): String {
            if (text == null) {
                return ""
            }
            return text.replace('\n', ' ').replace('\r', ' ')
        }

        private fun timeNow(): String = TimeFormat.format(System.currentTimeMillis())

        private fun chooseDirectory(context: Context): File {
            val external = context.getExternalFilesDir(DIRECTORY)
            var directory = external ?: File(context.filesDir, DIRECTORY)
            if (!directory.exists() && !directory.mkdirs()) {
                val cache = File(context.cacheDir, DIRECTORY)
                if (!cache.exists()) {
                    cache.mkdirs()
                }
                directory = cache
            }
            return directory
        }

        @Suppress("DEPRECATION")
        private fun version(context: Context): String = try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
            info.versionName + "(" + code + ")"
        } catch (ignored: Throwable) {
            "?"
        }

        private fun deviceName(): String {
            val model = Build.MODEL?.trim().orEmpty()
            if (model.isNotEmpty()) {
                return model
            }
            val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
            return if (manufacturer.isEmpty()) "device" else manufacturer
        }

        private fun logcat(message: String, error: Throwable) {
            if (BuildConfig.DEBUG) {
                android.util.Log.println(android.util.Log.ERROR, "BK_Log", "$message: $error")
            }
        }
    }

    private object TimeFormat {
        private val FORMAT = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
        }

        fun format(now: Long): String = FORMAT.get().format(Date(now))
    }
}
