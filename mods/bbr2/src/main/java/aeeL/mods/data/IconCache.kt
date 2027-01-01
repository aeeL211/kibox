package aeeL.mods.data

import aeeL.mods.util.Log
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Loads floating icons from a URL, data URI, or file, then decodes them
 * into a Drawable via [IconImage]. Does not use a WebView.
 *
 * The URL is not downloaded again each time the menu opens. The order is memory
 * (for the lifetime of the process), the file in cacheDir/ikon, then the network.
 * Files older than [REFRESH_AFTER_MS] are still used immediately and
 * refreshed silently for the next open. Only one icon is stored: the old URL
 * file is deleted as soon as the new URL is downloaded successfully.
 */
object IconCache {
    private const val TAG = "Icon"
    private const val CACHE_FOLDER = "ikon"
    private const val MAX_BYTES = 3 * 1024 * 1024
    private const val TIMEOUT_MS = 8000
    private const val MAX_REDIRECTS = 5
    private const val REFRESH_AFTER_MS = 7L * 24L * 60L * 60L * 1000L

    /** Called on the main thread. */
    interface LoadListener {
        fun onLoaded(icon: Drawable)

        fun onFailed()
    }

    private val memoryLock = Any()
    private val writeLock = Any()
    private var memorySource: String? = null
    private var memoryContent: ByteArray? = null

    // The source the menu currently shows. A background refresh for an older
    // source must not write or prune the cache after the user picked a new one.
    @Volatile
    private var activeSource = ""

    @JvmStatic
    fun loadIcon(context: Context, source: String?, listener: LoadListener) {
        val appContext = context.applicationContext ?: context
        val mainHandler = Handler(Looper.getMainLooper())
        val requested = source ?: ""
        activeSource = requested

        Thread({
            var result: Drawable? = null
            try {
                val content = readContent(appContext, requested)
                if (content != null) {
                    result = IconImage.create(appContext.resources, content)
                }
            } catch (t: Throwable) {
                Log.d(TAG, "Icon failed to load", t)
            }
            val icon = result
            mainHandler.post {
                if (icon != null) {
                    listener.onLoaded(icon)
                } else {
                    listener.onFailed()
                }
            }
        }, "IkonCache").start()
    }

    private fun readContent(appContext: Context, source: String): ByteArray? {
        val fromMemory = readMemory(source)
        if (fromMemory != null) {
            return fromMemory
        }

        var content: ByteArray? =
            if (source.startsWith("https://")) {
                readFromUrl(appContext, source)
            } else if (source.startsWith("http://")) {
                // Cleartext image loads can be changed on the network, so they are
                // not accepted. The menu keeps the built-in icon.
                Log.d(TAG, "Icon URL ignored: HTTP is not allowed")
                null
            } else if (source.startsWith("data:")) {
                decodeDataUri(source)
            } else {
                readFile(File(if (source.startsWith("file://")) source.substring(7) else source))
            }

        if (content != null && hasImageSignature(content)) {
            storeMemory(source, content)
        } else {
            content = null
        }
        return content
    }

    private fun readFromUrl(appContext: Context, url: String): ByteArray? {
        val file = fileForUrl(appContext, url)

        if (file.isFile && file.length() > 0) {
            val content = readFile(file)
            if (content != null && hasImageSignature(content)) {
                if (System.currentTimeMillis() - file.lastModified() > REFRESH_AFTER_MS) {
                    refreshLater(appContext, url, file)
                }
                return content
            }
            // Corrupt file: discard it, then download it again.
            file.delete()
        }

        val content = downloadContent(url)
        if (content == null || !hasImageSignature(content)) {
            return null
        }
        writeFile(appContext, url, file, content)
        return content
    }

    private fun decodeDataUri(uri: String): ByteArray? {
        val comma = uri.indexOf(',')
        if (comma < 0) {
            return null
        }
        try {
            return Base64.decode(uri.substring(comma + 1), Base64.DEFAULT)
        } catch (t: Throwable) {
            return null
        }
    }

    /** Refreshes the old file on its own thread; the result is used on the next open. */
    private fun refreshLater(appContext: Context, url: String, file: File) {
        Thread({
            val content = downloadContent(url)
            if (content == null || !hasImageSignature(content)) {
                // Failed: extend the file's age so it is not retried on every entry.
                file.setLastModified(System.currentTimeMillis())
            } else {
                writeFile(appContext, url, file, content)
            }
        }, "IkonCache-segar").start()
    }

    private fun cacheFolder(appContext: Context): File {
        val folder = File(appContext.cacheDir, CACHE_FOLDER)
        if (!folder.isDirectory) {
            folder.mkdirs()
        }
        return folder
    }

    private fun fileForUrl(appContext: Context, url: String): File =
        File(cacheFolder(appContext), sha1Hex(url) + ".img")

    private fun writeFile(appContext: Context, source: String, file: File, content: ByteArray) {
        synchronized(writeLock) {
            // The user may have picked another icon while this one downloaded.
            if (source != activeSource) {
                return
            }
            var temporary: File? = null
            var output: FileOutputStream? = null
            try {
                // A unique temp per write, so two downloads never share a name.
                val created = File.createTempFile("ikon-", ".tmp", cacheFolder(appContext))
                temporary = created
                val stream = FileOutputStream(created)
                output = stream
                stream.write(content)
                stream.flush()
                stream.close()
                output = null
                // rename() replaces the target, so the old file never has to be
                // deleted first and there is no window without a cache file.
                if (!created.renameTo(file)) {
                    created.delete()
                    return
                }
                temporary = null
                // Only one icon is stored: files belonging to other URLs are deleted.
                val files = cacheFolder(appContext).listFiles()
                if (files != null) {
                    for (cached in files) {
                        if (cached != file) {
                            cached.delete()
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.d(TAG, "Icon failed to save", t)
            } finally {
                if (output != null) {
                    try {
                        output.close()
                    } catch (ignored: Throwable) {
                    }
                }
                if (temporary != null) {
                    temporary.delete()
                }
            }
        }
    }

    private fun readFile(file: File): ByteArray? {
        if (!file.isFile || file.length() > MAX_BYTES) {
            return null
        }
        var input: FileInputStream? = null
        try {
            val stream = FileInputStream(file)
            input = stream
            val output = ByteArrayOutputStream(file.length().toInt())
            val buffer = ByteArray(8192)
            while (true) {
                val read = stream.read(buffer)
                if (read == -1) {
                    break
                }
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        } catch (t: Throwable) {
            return null
        } finally {
            if (input != null) {
                try {
                    input.close()
                } catch (ignored: Throwable) {
                }
            }
        }
    }

    private fun downloadContent(address: String): ByteArray? {
        var connection: HttpURLConnection? = null
        try {
            var currentUrl = address
            for (i in 0 until MAX_REDIRECTS) {
                val open = URL(currentUrl).openConnection() as HttpURLConnection
                connection = open
                open.connectTimeout = TIMEOUT_MS
                open.readTimeout = TIMEOUT_MS
                open.instanceFollowRedirects = false
                open.setRequestProperty("User-Agent", "Mozilla/5.0")
                val status = open.responseCode

                if (status >= 300 && status < 400) {
                    val location = open.getHeaderField("Location")
                    open.disconnect()
                    connection = null
                    if (location == null) {
                        return null
                    }
                    val next = URL(URL(currentUrl), location)
                    // A secure URL must not downgrade to cleartext through a redirect.
                    if (next.protocol != "https") {
                        return null
                    }
                    currentUrl = next.toString()
                    continue
                }
                if (status != 200) {
                    return null
                }

                val contentLength = open.contentLength
                if (contentLength > MAX_BYTES) {
                    return null
                }

                val input = open.inputStream
                val output =
                    ByteArrayOutputStream(if (contentLength > 0) contentLength else 16 * 1024)
                val buffer = ByteArray(8192)
                var totalBytes = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) {
                        break
                    }
                    totalBytes += read
                    if (totalBytes > MAX_BYTES) {
                        return null
                    }
                    output.write(buffer, 0, read)
                }
                input.close()
                return output.toByteArray()
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Icon failed to download", t)
        } finally {
            if (connection != null) {
                connection.disconnect()
            }
        }
        return null
    }

    /** Checks the file's leading signature so an HTML error page is not stored. */
    private fun hasImageSignature(content: ByteArray?): Boolean {
        if (content == null || content.size < 12) {
            return false
        }
        if (content[0] == 'G'.code.toByte() && content[1] == 'I'.code.toByte() &&
            content[2] == 'F'.code.toByte() && content[3] == '8'.code.toByte()
        ) {
            return true
        }
        if ((content[0].toInt() and 0xFF) == 0x89 && content[1] == 'P'.code.toByte() &&
            content[2] == 'N'.code.toByte() && content[3] == 'G'.code.toByte()
        ) {
            return true
        }
        if ((content[0].toInt() and 0xFF) == 0xFF && (content[1].toInt() and 0xFF) == 0xD8) {
            return true
        }
        if (content[0] == 'R'.code.toByte() && content[1] == 'I'.code.toByte() &&
            content[2] == 'F'.code.toByte() && content[3] == 'F'.code.toByte() &&
            content[8] == 'W'.code.toByte() && content[9] == 'E'.code.toByte() &&
            content[10] == 'B'.code.toByte() && content[11] == 'P'.code.toByte()
        ) {
            return true
        }
        return content[0] == 'B'.code.toByte() && content[1] == 'M'.code.toByte()
    }

    private fun sha1Hex(text: String): String {
        try {
            val digest = MessageDigest.getInstance("SHA-1")
            val hash = digest.digest(text.toByteArray(Charsets.UTF_8))
            val hex = StringBuilder()
            for (value in hash) {
                hex.append("%02x".format(value.toInt() and 0xFF))
            }
            return hex.toString()
        } catch (t: Throwable) {
            return text.hashCode().toString()
        }
    }

    private fun readMemory(source: String): ByteArray? {
        synchronized(memoryLock) {
            return if (source == memorySource) memoryContent else null
        }
    }

    private fun storeMemory(source: String, content: ByteArray) {
        synchronized(memoryLock) {
            memorySource = source
            memoryContent = content
        }
    }
}
