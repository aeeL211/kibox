package aeeL.kibox.mods

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val nativePath = "lib/arm64-v8a/libswlmod.so"
    private val hash = "a".repeat(64)

    private fun manifestJson(
        id: String = "swl",
        versionCode: Long = 1100,
        game: String = "com.maxgames.stickwarlegacy",
    ): String = """
        {
          "schema": 1, "id": "$id", "name": "Mod $id", "game": "$game",
          "versionCode": $versionCode, "versionName": "1.1",
          "minKiboxVersion": 1000, "abi": "arm64-v8a",
          "native": "$nativePath",
          "settings": [
            {"type": "toggle", "key": "free_iap", "label": "Free IAP", "default": true},
            {"type": "number", "key": "control_all_mode", "label": "Control all",
             "min": 0, "max": 2, "step": 1, "default": 0}
          ],
          "files": {"$nativePath": "$hash"}
        }
    """.trimIndent()

    private fun install(
        filesDir: File,
        id: String,
        version: Long,
        json: String = manifestJson(id, version),
    ): File {
        val dir = File(filesDir, "mods/$id/$version")
        dir.mkdirs()
        File(dir, "mod.json").writeText(json)
        return dir
    }

    @Test
    fun activePackagePicksNewestValidVersion() {
        val filesDir = temp.newFolder("files")
        val store = ModStore(filesDir, temp.newFolder("cache"))
        assertNull(store.activePackage("swl"))

        val first = install(filesDir, "swl", 1100)
        assertEquals(1100L, store.activePackage("swl")?.manifest?.versionCode)
        assertEquals(first, store.activePackage("swl")?.directory)

        install(filesDir, "swl", 1200, "{broken")
        install(filesDir, "swl", 1300, manifestJson(versionCode = 999))
        install(filesDir, "swl", 1400, manifestJson(id = "boku"))
        assertEquals(1100L, store.activePackage("swl")?.manifest?.versionCode)

        val newest = install(filesDir, "swl", 1500)
        assertEquals(1500L, store.activePackage("swl")?.manifest?.versionCode)
        assertEquals(newest, store.activePackage("swl")?.directory)
        assertNull(store.activePackage("boku"))
    }

    @Test
    fun enabledStateIsPerModAndSpace() {
        val filesDir = temp.newFolder("files")
        val store = ModStore(filesDir, temp.newFolder("cache"))
        assertFalse(store.isEnabled("swl", 0))
        assertFalse(store.isEnabled("swl", 1))

        store.setEnabled("swl", 0, true)
        assertTrue(store.isEnabled("swl", 0))
        assertFalse(store.isEnabled("swl", 1))
        assertFalse(store.isEnabled("boku", 0))
        assertEquals("1\n", File(filesDir, "mod_state/swl/0.enabled").readText())

        store.setEnabled("swl", 0, false)
        assertFalse(store.isEnabled("swl", 0))
    }

    @Test
    fun effectiveSettingsUseDefaultsAndRejectInvalidStoredValues() {
        val filesDir = temp.newFolder("files")
        val store = ModStore(filesDir, temp.newFolder("cache"))
        val manifest = ModManifestParser.parse(manifestJson())

        assertEquals(
            mapOf("free_iap" to "1", "control_all_mode" to "0"),
            store.effectiveSettings(manifest, 0),
        )

        val state = File(filesDir, "mod_state/swl/0.settings")
        state.parentFile.mkdirs()
        state.writeText("free_iap=0\ncontrol_all_mode=2\n")
        assertEquals(
            mapOf("free_iap" to "0", "control_all_mode" to "2"),
            store.effectiveSettings(manifest, 0),
        )
        assertEquals(
            mapOf("free_iap" to "1", "control_all_mode" to "0"),
            store.effectiveSettings(manifest, 1),
        )

        state.writeText("free_iap=maybe\ncontrol_all_mode=9\nunknown=value\n")
        assertEquals(
            mapOf("free_iap" to "1", "control_all_mode" to "0"),
            store.effectiveSettings(manifest, 0),
        )
    }

    @Test
    fun setSettingUpdatesOnlyTheChosenKeyAndSpace() {
        val filesDir = temp.newFolder("files")
        val store = ModStore(filesDir, temp.newFolder("cache"))
        val manifest = ModManifestParser.parse(manifestJson())

        store.setSetting("swl", 0, "free_iap", "0")
        store.setSetting("swl", 0, "control_all_mode", "2")
        assertEquals(
            mapOf("free_iap" to "0", "control_all_mode" to "2"),
            store.effectiveSettings(manifest, 0),
        )
        assertEquals(
            mapOf("free_iap" to "1", "control_all_mode" to "0"),
            store.effectiveSettings(manifest, 1),
        )
    }

    @Test
    fun writeRuntimeSettingsWritesFlatKeyValueFile() {
        val filesDir = temp.newFolder("files")
        val store = ModStore(filesDir, temp.newFolder("cache"))
        val file = store.writeRuntimeSettings(
            "swl",
            3,
            mapOf("free_iap" to "1", "control_all_mode" to "2"),
        )
        assertEquals(File(filesDir, "mod_runtime/swl/3/mod_settings.txt"), file)
        assertEquals("free_iap=1\ncontrol_all_mode=2\n", file.readText())

        val empty = store.writeRuntimeSettings("swl", 4, emptyMap())
        assertEquals("", empty.readText())
    }

    @Test
    fun modFilesVerifiesSha256() {
        val file = temp.newFile("payload.bin")
        file.writeText("abc")
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(expected, ModFiles.sha256(file))
        assertTrue(ModFiles.verify(file, expected))
        assertFalse(ModFiles.verify(file, "0".repeat(64)))
        assertFalse(ModFiles.verify(temp.root.resolve("missing.bin"), expected))
        assertNull(ModFiles.sha256(temp.root.resolve("missing.bin")))
    }
}
