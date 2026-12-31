package aeeL.kibox.mods

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Parses and validates a mod package's `mod.json` against schema 1. */
object ModManifestParser {
    const val SCHEMA = 1
    const val ABI_ARM64 = "arm64-v8a"

    private const val MAX_MANIFEST_CHARS = 1 shl 20
    private val ID_PATTERN = Regex("[a-z0-9][a-z0-9_-]{0,31}")
    private val PACKAGE_PATTERN = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val ENTRY_PATTERN = Regex("[A-Za-z_\$][A-Za-z0-9_\$]*(\\.[A-Za-z_\$][A-Za-z0-9_\$]*)*")
    private val SHA256_PATTERN = Regex("[0-9a-f]{64}")

    fun parse(json: String): ModManifest {
        if (json.length > MAX_MANIFEST_CHARS) {
            throw ModPackageException("Invalid mod.json: document is too large")
        }
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw ModPackageException("Invalid mod.json: ${e.message}")
        }
        return parseManifest(root)
    }

    private fun parseManifest(obj: JSONObject): ModManifest {
        val schema = obj.requireLong("schema").toIntExact("schema")
        if (schema != SCHEMA) {
            fail("unsupported schema $schema")
        }
        val id = obj.requireString("id")
        if (!ID_PATTERN.matches(id)) {
            fail("invalid id '$id'")
        }
        val name = obj.requireString("name")
        if (name.isBlank()) {
            fail("name is empty")
        }
        val game = obj.requireString("game")
        if (!PACKAGE_PATTERN.matches(game)) {
            fail("invalid game package '$game'")
        }
        val versionCode = obj.requireLong("versionCode")
        if (versionCode <= 0) {
            fail("versionCode must be positive")
        }
        val versionName = obj.requireString("versionName")
        if (versionName.isBlank()) {
            fail("versionName is empty")
        }
        val minKiboxVersion = obj.requireLong("minKiboxVersion").toIntExact("minKiboxVersion")
        if (minKiboxVersion <= 0) {
            fail("minKiboxVersion must be positive")
        }
        val abi = obj.requireString("abi")
        if (abi != ABI_ARM64) {
            fail("unsupported abi '$abi'")
        }
        val native = obj.requireString("native")
        if (!isSafeRelativePath(native) ||
            !native.startsWith("lib/$ABI_ARM64/") ||
            !native.endsWith(".so")
        ) {
            fail("invalid native path '$native'")
        }
        val dex = obj.optionalString("dex")
        if (dex != null && (!isSafeRelativePath(dex) || !dex.endsWith(".dex"))) {
            fail("invalid dex path '$dex'")
        }
        val entry = obj.optionalString("entry")
        if (dex != null && (entry == null || !ENTRY_PATTERN.matches(entry))) {
            fail("entry must name the dex entry class")
        }
        if (dex == null && entry != null) {
            fail("entry requires dex")
        }
        val settings = parseSettings(obj.opt("settings"))
        val files = parseFiles(obj.requireObject("files"))
        if (!files.containsKey(native)) {
            fail("files is missing $native")
        }
        if (dex != null && !files.containsKey(dex)) {
            fail("files is missing $dex")
        }
        return ModManifest(
            schema = schema,
            id = id,
            name = name,
            game = game,
            versionCode = versionCode,
            versionName = versionName,
            minKiboxVersion = minKiboxVersion,
            abi = abi,
            native = native,
            dex = dex,
            entry = entry,
            settings = settings,
            files = files,
        )
    }

    private fun parseSettings(value: Any?): List<ModSettingSpec> {
        if (value == null || value === JSONObject.NULL) {
            return emptyList()
        }
        val array = value as? JSONArray ?: fail("settings must be an array")
        val seenKeys = HashSet<String>()
        return (0 until array.length()).map { index ->
            val obj = array.opt(index) as? JSONObject
                ?: fail("settings[$index] must be an object")
            val type = obj.requireString("type")
            val key = obj.requireString("key")
            if (key.isBlank()) {
                fail("settings[$index].key is empty")
            }
            if (!seenKeys.add(key)) {
                fail("duplicate setting key '$key'")
            }
            val label = obj.requireString("label")
            if (label.isBlank()) {
                fail("settings[$index].label is empty")
            }
            when (type) {
                "toggle" -> ModSettingSpec.Toggle(
                    key = key,
                    label = label,
                    default = obj.requireBoolean("default"),
                )
                "number" -> parseNumberSetting(obj, index, key, label)
                else -> fail("settings[$index] has unknown type '$type'")
            }
        }
    }

    private fun parseNumberSetting(
        obj: JSONObject,
        index: Int,
        key: String,
        label: String,
    ): ModSettingSpec.Number {
        val minimum = obj.requireLong("min").toIntExact("settings[$index].min")
        val maximum = obj.requireLong("max").toIntExact("settings[$index].max")
        val step = obj.requireLong("step").toIntExact("settings[$index].step")
        val default = obj.requireLong("default").toIntExact("settings[$index].default")
        if (step <= 0) {
            fail("settings[$index].step must be positive")
        }
        if (minimum > maximum) {
            fail("settings[$index].min exceeds max")
        }
        if (default < minimum || default > maximum) {
            fail("settings[$index].default is out of range")
        }
        if ((default.toLong() - minimum.toLong()) % step.toLong() != 0L) {
            fail("settings[$index].default is off step")
        }
        return ModSettingSpec.Number(
            key = key,
            label = label,
            minimum = minimum,
            maximum = maximum,
            step = step,
            default = default,
            unit = obj.optionalString("unit"),
            options = parseStringList(obj.opt("options"), "settings[$index].options"),
        )
    }

    private fun parseFiles(obj: JSONObject): Map<String, String> {
        if (obj.length() == 0) {
            fail("files is empty")
        }
        val result = LinkedHashMap<String, String>()
        val paths = obj.keys()
        while (paths.hasNext()) {
            val path = paths.next()
            if (!isSafeRelativePath(path)) {
                fail("invalid file path '$path'")
            }
            val hash = obj.opt(path) as? String ?: fail("hash for '$path' must be a string")
            if (!SHA256_PATTERN.matches(hash)) {
                fail("invalid sha256 for '$path'")
            }
            result[path] = hash
        }
        return result
    }

    private fun parseStringList(value: Any?, field: String): List<String> {
        if (value == null || value === JSONObject.NULL) {
            return emptyList()
        }
        val array = value as? JSONArray ?: fail("$field must be an array")
        return (0 until array.length()).map { index ->
            array.opt(index) as? String ?: fail("$field[$index] must be a string")
        }
    }

    internal fun isSafeRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.length > 240 || path.startsWith('/') || path.contains('\\')) {
            return false
        }
        if (path.any { it.code < 0x20 }) {
            return false
        }
        return path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }
    }

    private fun fail(message: String): Nothing = throw ModPackageException(message)

    private fun JSONObject.requireValue(key: String): Any {
        if (!has(key) || isNull(key)) {
            fail("missing field '$key'")
        }
        return get(key)
    }

    private fun JSONObject.requireString(key: String): String =
        requireValue(key) as? String ?: fail("field '$key' must be a string")

    private fun JSONObject.optionalString(key: String): String? {
        if (!has(key) || isNull(key)) {
            return null
        }
        return get(key) as? String ?: fail("field '$key' must be a string or null")
    }

    private fun JSONObject.requireLong(key: String): Long {
        val value = requireValue(key)
        return when (value) {
            is Int -> value.toLong()
            is Long -> value
            else -> fail("field '$key' must be an integer")
        }
    }

    private fun JSONObject.requireBoolean(key: String): Boolean =
        requireValue(key) as? Boolean ?: fail("field '$key' must be a boolean")

    private fun JSONObject.requireObject(key: String): JSONObject =
        requireValue(key) as? JSONObject ?: fail("field '$key' must be an object")

    private fun Long.toIntExact(field: String): Int {
        if (this < Int.MIN_VALUE || this > Int.MAX_VALUE) {
            fail("'$field' is out of range")
        }
        return toInt()
    }
}
