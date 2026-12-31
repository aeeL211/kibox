package aeeL.kibox.mods

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModManifestParserTest {
    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)
    private val hashC = "c".repeat(64)

    private fun swlJson(
        schema: Int = 1,
        id: String = "swl",
        name: String = "SWL Mod",
        game: String = "com.maxgames.stickwarlegacy",
        native: String = "lib/arm64-v8a/libswlmod.so",
        abi: String = "arm64-v8a",
        extraSettings: String = "",
        files: String = "\"$native\": \"$hashA\"",
    ): String = """
        {
          "schema": $schema,
          "id": "$id",
          "name": "$name",
          "game": "$game",
          "versionCode": 1100,
          "versionName": "1.1",
          "minKiboxVersion": 1000,
          "abi": "$abi",
          "native": "$native",
          "dex": null,
          "entry": null,
          "settings": [
            {"type": "toggle", "key": "free_iap", "label": "Free IAP", "default": true},
            {"type": "number", "key": "control_all_mode", "label": "Control all",
             "min": 0, "max": 2, "step": 1, "default": 1, "unit": "x",
             "options": ["Off", "Auto", "All"]}$extraSettings
          ],
          "files": { $files }
        }
    """.trimIndent()

    @Test
    fun parsesSwlManifest() {
        val manifest = ModManifestParser.parse(swlJson())
        assertEquals(1, manifest.schema)
        assertEquals("swl", manifest.id)
        assertEquals("SWL Mod", manifest.name)
        assertEquals("com.maxgames.stickwarlegacy", manifest.game)
        assertEquals(1100L, manifest.versionCode)
        assertEquals("1.1", manifest.versionName)
        assertEquals(1000, manifest.minKiboxVersion)
        assertEquals("arm64-v8a", manifest.abi)
        assertEquals("lib/arm64-v8a/libswlmod.so", manifest.native)
        assertNull(manifest.dex)
        assertNull(manifest.entry)
        assertEquals(2, manifest.settings.size)

        val toggle = manifest.settings[0] as ModSettingSpec.Toggle
        assertEquals("free_iap", toggle.key)
        assertEquals("Free IAP", toggle.label)
        assertEquals(true, toggle.default)

        val number = manifest.settings[1] as ModSettingSpec.Number
        assertEquals("control_all_mode", number.key)
        assertEquals(0, number.minimum)
        assertEquals(2, number.maximum)
        assertEquals(1, number.step)
        assertEquals(1, number.default)
        assertEquals("x", number.unit)
        assertEquals(listOf("Off", "Auto", "All"), number.options)
        assertEquals(mapOf("lib/arm64-v8a/libswlmod.so" to hashA), manifest.files)
    }

    @Test
    fun parsesBokuManifestWithDex() {
        val json = """
            {
              "schema": 1,
              "id": "boku",
              "name": "Boku Menu",
              "game": "com.pixticle.bokuboku",
              "versionCode": 1500,
              "versionName": "1.5",
              "minKiboxVersion": 1000,
              "abi": "arm64-v8a",
              "native": "lib/arm64-v8a/libbokumod.so",
              "dex": "classes.dex",
              "entry": "aeeL.mods.boku.Entry",
              "files": {
                "lib/arm64-v8a/libbokumod.so": "$hashA",
                "classes.dex": "$hashB",
                "assets/font.ttf": "$hashC"
              }
            }
        """.trimIndent()
        val manifest = ModManifestParser.parse(json)
        assertEquals("boku", manifest.id)
        assertEquals("classes.dex", manifest.dex)
        assertEquals("aeeL.mods.boku.Entry", manifest.entry)
        assertEquals(3, manifest.files.size)
        assertTrue(manifest.settings.isEmpty())
    }

    @Test
    fun parsesJsonStringEscapes() {
        val manifest = ModManifestParser.parse(swlJson(name = "SWL \\u25c6 \\\"Mod\\\"\\n"))
        assertEquals("SWL \u25C6 \"Mod\"\n", manifest.name)
    }

    @Test
    fun rejectsUnsupportedSchema() {
        assertRejected(swlJson(schema = 2), "unsupported schema 2")
    }

    @Test
    fun rejectsUnsupportedAbi() {
        assertRejected(swlJson(abi = "armeabi-v7a"), "unsupported abi")
    }

    @Test
    fun rejectsNativePathOutsideArm64Lib() {
        assertRejected(swlJson(native = "lib/armeabi-v7a/libswlmod.so"), "invalid native path")
        assertRejected(swlJson(native = "lib/arm64-v8a/../evil.so"), "invalid native path")
        assertRejected(swlJson(native = "/lib/arm64-v8a/libswlmod.so"), "invalid native path")
    }

    @Test
    fun rejectsInvalidIdAndGame() {
        assertRejected(swlJson(id = "SWL"), "invalid id")
        assertRejected(swlJson(game = "stickwar"), "invalid game package")
    }

    @Test
    fun rejectsFilesMissingNativeOrBadHash() {
        assertRejected(
            swlJson(files = "\"assets/readme.txt\": \"$hashB\""),
            "files is missing lib/arm64-v8a/libswlmod.so",
        )
        assertRejected(
            swlJson(files = "\"lib/arm64-v8a/libswlmod.so\": \"${"A".repeat(64)}\""),
            "invalid sha256",
        )
        assertRejected(swlJson(files = ""), "files is empty")
        assertRejected(
            swlJson(files = "\"../evil.so\": \"$hashA\""),
            "invalid file path",
        )
    }

    @Test
    fun rejectsDexContractViolations() {
        val missingEntry = swlJson().replace(
            "\"dex\": null,",
            "\"dex\": \"classes.dex\",",
        ).replace(
            "\"lib/arm64-v8a/libswlmod.so\": \"$hashA\"",
            "\"lib/arm64-v8a/libswlmod.so\": \"$hashA\", \"classes.dex\": \"$hashB\"",
        )
        assertRejected(missingEntry, "entry must name")

        val entryWithoutDex = swlJson().replace(
            "\"entry\": null",
            "\"entry\": \"aeeL.mods.Entry\"",
        )
        assertRejected(entryWithoutDex, "entry requires dex")

        val dexTraversal = """
            {
              "schema": 1, "id": "boku", "name": "Boku", "game": "com.pixticle.bokuboku",
              "versionCode": 1500, "versionName": "1.5", "minKiboxVersion": 1000,
              "abi": "arm64-v8a", "native": "lib/arm64-v8a/libmod.so",
              "dex": "../classes.dex", "entry": "a.m.e.Entry",
              "files": {"lib/arm64-v8a/libmod.so": "$hashA", "../classes.dex": "$hashB"}
            }
        """.trimIndent()
        assertRejected(dexTraversal, "invalid dex path")
    }

    @Test
    fun rejectsDuplicateOrInvalidSettings() {
        assertRejected(
            swlJson(
                extraSettings = """,
                    {"type": "toggle", "key": "free_iap", "label": "Duplicate", "default": false}
                """.trimIndent(),
            ),
            "duplicate setting key 'free_iap'",
        )
        val offStep = swlJson().replace("\"step\": 1", "\"step\": 2")
        assertRejected(offStep, "off step")
        val outOfRange = swlJson().replace("\"default\": 1, \"unit\"", "\"default\": 3, \"unit\"")
        assertRejected(outOfRange, "out of range")
        val badType = swlJson().replace("\"type\": \"toggle\"", "\"type\": \"slider\"")
        assertRejected(badType, "unknown type")
        val badToggleDefault = swlJson().replace("\"default\": true", "\"default\": 1")
        assertRejected(badToggleDefault, "must be a boolean")
    }

    @Test
    fun rejectsMissingFieldsAndMalformedJson() {
        assertRejected(swlJson().replace("\"name\": \"SWL Mod\",", ""), "missing field 'name'")
        assertRejected("{\"schema\": 1, \"name\": \"x\"", "Invalid mod.json")
        assertRejected("not json", "Invalid mod.json")
        val fractional = swlJson().replace("\"versionCode\": 1100", "\"versionCode\": 1.1e3")
        assertRejected(fractional, "must be an integer")
    }

    @Test
    fun safeRelativePathsRejectTraversal() {
        assertEquals(true, ModManifestParser.isSafeRelativePath("lib/arm64-v8a/libx.so"))
        assertEquals(false, ModManifestParser.isSafeRelativePath("lib//x.so"))
        assertEquals(false, ModManifestParser.isSafeRelativePath("lib/./x.so"))
        assertEquals(false, ModManifestParser.isSafeRelativePath("lib/../x.so"))
        assertEquals(false, ModManifestParser.isSafeRelativePath("lib\\x.so"))
        assertEquals(false, ModManifestParser.isSafeRelativePath("lib/trailing/"))
    }

    private fun assertRejected(json: String, fragment: String) {
        try {
            ModManifestParser.parse(json)
            throw AssertionError("Expected ModPackageException containing '$fragment'")
        } catch (e: ModPackageException) {
            assertTrue(
                "Message '${e.message}' should contain '$fragment'",
                e.message.orEmpty().contains(fragment),
            )
        }
    }
}
