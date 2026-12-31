package aeeL.kibox.mods

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One mod release listed in the public mirror's `mods.json`. */
data class ModPackageInfo(
    val id: String,
    val game: String,
    val versionCode: Long,
    val versionName: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val minKiboxVersion: Long,
    val notes: String = "",
)

/** Parses and caches the public package index. */
object ModIndex {
    const val URL = "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/mods.json"
    private const val MAX_INDEX_CHARS = 1 shl 20
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val ID_PATTERN = "[a-z0-9][a-z0-9_-]{0,31}"
    private const val SHA256_PATTERN = "[0-9a-f]{64}"

    fun parse(json: String): Map<String, ModPackageInfo> {
        if (json.length > MAX_INDEX_CHARS) {
            throw ModPackageException("Invalid mods.json: document is too large")
        }
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw ModPackageException("Invalid mods.json: ${e.message}")
        }
        if (root.optInt("schema", -1) != 1) {
            throw ModPackageException("Unsupported mods.json schema")
        }
        val mods = root.optJSONArray("mods") ?: return emptyMap()
        val result = LinkedHashMap<String, ModPackageInfo>()
        for (index in 0 until mods.length()) {
            val obj = mods.optJSONObject(index)
                ?: throw ModPackageException("mods[$index] is not an object")
            val id = obj.requireString("id")
            if (!Regex(ID_PATTERN).matches(id)) {
                throw ModPackageException("mods[$index] has invalid id '$id'")
            }
            if (result.containsKey(id)) {
                throw ModPackageException("Duplicate mod id '$id'")
            }
            val url = obj.requireString("url")
            if (!url.startsWith("https://")) {
                throw ModPackageException("mods[$index] url must be https")
            }
            val size = obj.optLong("size", -1L)
            if (size <= 0) {
                throw ModPackageException("mods[$index] has invalid size")
            }
            val sha256 = obj.requireString("sha256")
            if (!Regex(SHA256_PATTERN).matches(sha256)) {
                throw ModPackageException("mods[$index] has invalid sha256")
            }
            val versionCode = obj.optLong("versionCode", -1L)
            val minKibox = obj.optLong("minKiboxVersion", -1L)
            if (versionCode <= 0 || minKibox <= 0) {
                throw ModPackageException("mods[$index] has invalid versions")
            }
            result[id] = ModPackageInfo(
                id = id,
                game = obj.requireString("game"),
                versionCode = versionCode,
                versionName = obj.requireString("versionName"),
                url = url,
                size = size,
                sha256 = sha256,
                minKiboxVersion = minKibox,
                notes = obj.optString("notes", ""),
            )
        }
        return result
    }

    /** Downloads the raw index text; callers parse and cache it off the main thread. */
    @Throws(IOException::class)
    fun fetchText(url: String = URL): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP $code")
            }
            val builder = StringBuilder()
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8192)
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    if (builder.length + read > MAX_INDEX_CHARS) {
                        throw IOException("Package index is too large")
                    }
                    builder.append(buffer, 0, read)
                }
            }
            return builder.toString()
        } finally {
            connection.disconnect()
        }
    }

    private fun JSONObject.requireString(key: String): String {
        val value = opt(key) as? String
        if (value.isNullOrEmpty()) {
            throw ModPackageException("mods.json field '$key' must be a non-empty string")
        }
        return value
    }
}

/** Atomic cache of the last fetched `mods.json` under the host files dir. */
class ModIndexStore(filesDir: File) {
    private val file = File(filesDir, "package_index.json")

    fun readCachedText(): String? = try {
        if (file.isFile) file.readText(Charsets.UTF_8) else null
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    fun writeCachedText(text: String): Boolean = try {
        val parent = file.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
            false
        } else {
            val temp = File(parent, file.name + ".tmp")
            temp.writeText(text, Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                temp.delete()
            }
            true
        }
    } catch (e: IOException) {
        false
    } catch (e: SecurityException) {
        false
    }
}
