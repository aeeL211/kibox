package aeeL.kibox.components

import aeeL.kibox.mods.ModPackageException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** One optional component release listed in `mods.json`. */
data class ComponentPackageInfo(
    val id: String,
    val name: String,
    val description: String,
    val versionCode: Long,
    val versionName: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val minKiboxVersion: Long,
    val notes: List<String> = emptyList(),
)

/** One APK entry of a component package. */
data class ComponentApk(
    val packageName: String,
    val file: String,
    val sha256: String,
    val versionName: String? = null,
)

/** Parsed `component.json` of an extracted `.kzip` package. */
data class ComponentManifest(
    val id: String,
    val name: String,
    val versionCode: Long,
    val versionName: String,
    val minKiboxVersion: Long,
    val apks: List<ComponentApk>,
    val files: Map<String, String>,
)

/** Parses the `components` array of the public package index. */
object ComponentIndex {
    private const val MAX_INDEX_CHARS = 1 shl 20
    private const val ID_PATTERN = "[a-z0-9][a-z0-9_-]{0,31}"
    private const val SHA256_PATTERN = "[0-9a-f]{64}"

    fun parse(json: String): Map<String, ComponentPackageInfo> {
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
        val components = root.optJSONArray("components") ?: return emptyMap()
        val result = LinkedHashMap<String, ComponentPackageInfo>()
        for (index in 0 until components.length()) {
            val obj = components.optJSONObject(index)
                ?: throw ModPackageException("components[$index] is not an object")
            val id = obj.requireString("id")
            if (!Regex(ID_PATTERN).matches(id)) {
                throw ModPackageException("components[$index] has invalid id '$id'")
            }
            if (result.containsKey(id)) {
                throw ModPackageException("Duplicate component id '$id'")
            }
            val url = obj.requireString("url")
            if (!url.startsWith("https://")) {
                throw ModPackageException("components[$index] url must be https")
            }
            val size = obj.optLong("size", -1L)
            if (size <= 0) {
                throw ModPackageException("components[$index] has invalid size")
            }
            val sha256 = obj.requireString("sha256")
            if (!Regex(SHA256_PATTERN).matches(sha256)) {
                throw ModPackageException("components[$index] has invalid sha256")
            }
            val versionCode = obj.optLong("versionCode", -1L)
            val minKibox = obj.optLong("minKiboxVersion", -1L)
            if (versionCode <= 0 || minKibox <= 0) {
                throw ModPackageException("components[$index] has invalid versions")
            }
            result[id] = ComponentPackageInfo(
                id = id,
                name = obj.optString("name", "").ifEmpty { id },
                description = obj.optString("description", ""),
                versionCode = versionCode,
                versionName = obj.requireString("versionName"),
                url = url,
                size = size,
                sha256 = sha256,
                minKiboxVersion = minKibox,
                notes = parseNotes(obj),
            )
        }
        return result
    }

    private fun parseNotes(obj: JSONObject): List<String> {
        val array = obj.optJSONArray("notes")
        if (array != null) {
            val notes = ArrayList<String>(array.length())
            for (index in 0 until array.length()) {
                val note = array.optString(index, "")
                if (note.isNotEmpty()) {
                    notes.add(note)
                }
            }
            return notes
        }
        val single = obj.optString("notes", "")
        return if (single.isEmpty()) emptyList() else listOf(single)
    }

    internal fun JSONObject.requireString(key: String): String {
        val value = opt(key) as? String
        if (value.isNullOrEmpty()) {
            throw ModPackageException("mods.json field '$key' must be a non-empty string")
        }
        return value
    }
}

/** Parses `component.json` from an extracted component package. */
object ComponentManifestParser {
    private const val ID_PATTERN = "[a-z0-9][a-z0-9_-]{0,31}"
    private const val SHA256_PATTERN = "[0-9a-f]{64}"

    fun parse(json: String): ComponentManifest {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw ModPackageException("Invalid component.json: ${e.message}")
        }
        if (root.optInt("schema", -1) != 1) {
            throw ModPackageException("Unsupported component.json schema")
        }
        val id = requireString(root, "id")
        if (!Regex(ID_PATTERN).matches(id)) {
            throw ModPackageException("Invalid component id '$id'")
        }
        val versionCode = root.optLong("versionCode", -1L)
        val minKibox = root.optLong("minKiboxVersion", -1L)
        if (versionCode <= 0 || minKibox <= 0) {
            throw ModPackageException("Invalid component versions")
        }
        val versionName = requireString(root, "versionName")
        val filesObj = root.optJSONObject("files")
            ?: throw ModPackageException("component.json is missing files")
        val files = LinkedHashMap<String, String>()
        val keys = filesObj.keys()
        while (keys.hasNext()) {
            val path = keys.next()
            if (!isSafePath(path)) {
                throw ModPackageException("Unsafe path in component.json: $path")
            }
            val value = filesObj.opt(path) as? String
            if (value == null || !Regex(SHA256_PATTERN).matches(value)) {
                throw ModPackageException("Invalid checksum for $path")
            }
            files[path] = value
        }
        if (files.isEmpty()) {
            throw ModPackageException("component.json files list is empty")
        }
        val apksArray = root.optJSONArray("apks")
            ?: throw ModPackageException("component.json is missing apks")
        val apks = parseApks(apksArray, files)
        if (apks.isEmpty()) {
            throw ModPackageException("component.json has no APKs")
        }
        return ComponentManifest(
            id = id,
            name = requireString(root, "name"),
            versionCode = versionCode,
            versionName = versionName,
            minKiboxVersion = minKibox,
            apks = apks,
            files = files,
        )
    }

    private fun parseApks(array: JSONArray, files: Map<String, String>): List<ComponentApk> {
        val apks = ArrayList<ComponentApk>(array.length())
        val seen = HashSet<String>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index)
                ?: throw ModPackageException("apks[$index] is not an object")
            val packageName = requireString(obj, "package")
            val file = requireString(obj, "file")
            val sha256 = requireString(obj, "sha256")
            if (!isSafePath(file) || !file.startsWith("apks/")) {
                throw ModPackageException("Unsafe APK path: $file")
            }
            if (!Regex(SHA256_PATTERN).matches(sha256)) {
                throw ModPackageException("Invalid checksum for $file")
            }
            if (files[file] != sha256) {
                throw ModPackageException("APK checksum does not match files: $file")
            }
            if (!seen.add(file)) {
                throw ModPackageException("Duplicate APK path: $file")
            }
            val versionName = if (obj.has("versionName")) requireString(obj, "versionName") else null
            apks.add(
                ComponentApk(
                    packageName = packageName,
                    file = file,
                    sha256 = sha256,
                    versionName = versionName,
                ),
            )
        }
        return apks
    }

    private fun requireString(obj: JSONObject, key: String): String {
        val value = obj.opt(key) as? String
        if (value.isNullOrEmpty()) {
            throw ModPackageException("component.json field '$key' must be a non-empty string")
        }
        return value
    }

    private fun isSafePath(path: String): Boolean {
        if (path.isEmpty() || path.startsWith('/') || path.contains('\\')) {
            return false
        }
        if (path.any { it.code < 0x20 }) {
            return false
        }
        return path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }
    }
}

/** Finds extracted component versions under the host files directory. */
class ComponentStore(filesDir: File) {
    data class ActiveComponent(val directory: File, val manifest: ComponentManifest)

    private val root = File(filesDir, "components")

    fun activeComponent(id: String): ActiveComponent? {
        val dir = File(root, id)
        val versions = dir.listFiles()?.filter {
            it.isDirectory && it.name.toLongOrNull() != null
        } ?: return null
        val candidate = versions.maxByOrNull { it.name.toLong() } ?: return null
        val manifestFile = File(candidate, MANIFEST_NAME)
        if (!manifestFile.isFile) {
            return null
        }
        val manifest = try {
            ComponentManifestParser.parse(manifestFile.readText(Charsets.UTF_8))
        } catch (e: ModPackageException) {
            return null
        } catch (e: java.io.IOException) {
            return null
        } catch (e: SecurityException) {
            return null
        }
        if (manifest.id != id || manifest.versionCode != candidate.name.toLong()) {
            return null
        }
        return ActiveComponent(directory = candidate, manifest = manifest)
    }

    fun readAll(ids: Collection<String>): Map<String, ActiveComponent> {
        val result = LinkedHashMap<String, ActiveComponent>()
        for (id in ids) {
            activeComponent(id)?.let { result[id] = it }
        }
        return result
    }

    private companion object {
        const val MANIFEST_NAME = "component.json"
    }
}
