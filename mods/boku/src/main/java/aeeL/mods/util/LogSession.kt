package aeeL.mods.util

import android.annotation.TargetApi
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Session identity, the previous-exit marker, and the date shown in the header. */
internal object LogSession {

    private const val MARKER = "session.marker"
    private val RANDOM = SecureRandom()

    // Os.chmod takes a mode, and Kotlin has no octal literal.
    private const val MODE_FILE = 438 // 0666
    private const val MODE_DIRECTORY = 511 // 0777

    class Start(
        val sessionId: String,
        val date: String,
        val startedAt: Long,
        val previousReason: String?
    )

    fun begin(context: Context, directory: File): Start {
        val previousStart = readMarker(File(directory, MARKER))
        val previous = if (previousStart > 0) detectPrevious(context, previousStart) else null
        val now = System.currentTimeMillis()
        return Start(sessionId(), date(now), now, previous)
    }

    fun writeMarker(directory: File, start: Start) {
        val marker = File(directory, MARKER)
        try {
            FileOutputStream(marker, false).use { stream ->
                OutputStreamWriter(stream, StandardCharsets.UTF_8).use { writer ->
                    writer.write(start.sessionId)
                    writer.write('\n'.code)
                    writer.write(start.startedAt.toString())
                    writer.write('\n'.code)
                    writer.flush()
                    stream.fd.sync()
                }
            }
            chmod(marker.absolutePath)
        } catch (ignored: Throwable) {
            // A missing marker only removes the next session's abnormal-exit hint.
        }
    }

    fun date(now: Long): String = SimpleDateFormat("MM-dd", Locale.US).format(Date(now))

    fun abi(supported: Array<String>?): String {
        if (supported.isNullOrEmpty()) {
            return "?"
        }
        return when (val value = supported[0]) {
            "arm64-v8a" -> "arm64"
            "armeabi-v7a" -> "arm"
            else -> value
        }
    }

    fun chmod(path: String) {
        try {
            android.system.Os.chmod(path, MODE_FILE)
        } catch (ignored: Throwable) {
            // The app can still read its own file; only external tools lose access.
        }
    }

    fun chmodDirectory(path: String) {
        try {
            android.system.Os.chmod(path, MODE_DIRECTORY)
        } catch (ignored: Throwable) {
            // Same fallback as chmod(): the logger never fails because of mode.
        }
    }

    private fun readMarker(marker: File): Long {
        if (!marker.isFile) {
            return 0L
        }
        try {
            BufferedReader(
                InputStreamReader(FileInputStream(marker), StandardCharsets.UTF_8)
            ).use { reader ->
                reader.readLine()
                val line = reader.readLine()
                return if (line == null) 0L else line.trim().toLong()
            }
        } catch (ignored: Throwable) {
            return 0L
        }
    }

    private fun sessionId(): String {
        val bytes = ByteArray(2)
        RANDOM.nextBytes(bytes)
        val value = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        return String.format(Locale.US, "%04x", value)
    }

    private fun detectPrevious(context: Context, previousStart: Long): String? {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                return Api30.detect(context, previousStart)
            } catch (ignored: Throwable) {
                // Fall through to the marker-only answer.
            }
        }
        // Android 7 to 10 has no exit history. The marker means the process did
        // not start a new session cleanly, which is enough for one warning line.
        return ""
    }

    @TargetApi(30)
    private object Api30 {
        fun detect(context: Context, previousStart: Long): String? {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return ""
            val list = manager.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            val own = context.packageName
            for (info in list) {
                if (info.timestamp < previousStart) {
                    continue
                }
                val process = info.processName
                if (process != null && process != own) {
                    continue
                }
                val label = label(info)
                if (label != null) {
                    return label
                }
            }
            return null
        }

        private fun label(info: ApplicationExitInfo): String? {
            val reason = info.reason
            val description = info.description
            return when (reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE ->
                    if (description.isNullOrEmpty()) "native crash" else description

                ApplicationExitInfo.REASON_CRASH ->
                    if (description.isNullOrEmpty()) "Java crash" else description

                ApplicationExitInfo.REASON_ANR -> "ANR"

                ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"

                ApplicationExitInfo.REASON_SIGNALED ->
                    if (description.isNullOrEmpty()) "signal" else description

                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization failure"

                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "resource limit"

                ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency died"

                ApplicationExitInfo.REASON_USER_REQUESTED,
                ApplicationExitInfo.REASON_USER_STOPPED,
                ApplicationExitInfo.REASON_EXIT_SELF -> null

                else -> "exit reason $reason"
            }
        }
    }
}
