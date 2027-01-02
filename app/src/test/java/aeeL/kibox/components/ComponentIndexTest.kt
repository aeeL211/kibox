package aeeL.kibox.components

import aeeL.kibox.mods.ModIndex
import aeeL.kibox.mods.ModPackageException
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ComponentIndexTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val sha = "c".repeat(64)

    private fun validJson(
        url: String = "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/packages/gms-252432038.kzip",
        sha256: String = sha,
        notes: String = """["note one", "note two"]""",
        name: String = "\"name\": \"microG (Play Games)\",",
    ): String = """
        {
          "schema": 1,
          "mods": [],
          "components": [
            {
              "id": "gms", $name
              "description": "Google layer",
              "versionCode": 252432038, "versionName": "0.3.19.252432",
              "url": "$url", "size": 23456789, "sha256": "$sha256",
              "minKiboxVersion": 1000, "notes": $notes
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesComponentsAndLeavesModParserAlone() {
        val components = ComponentIndex.parse(validJson())
        val gms = components.getValue("gms")
        assertEquals("microG (Play Games)", gms.name)
        assertEquals("Google layer", gms.description)
        assertEquals(252432038L, gms.versionCode)
        assertEquals("0.3.19.252432", gms.versionName)
        assertEquals(23456789L, gms.size)
        assertEquals(sha, gms.sha256)
        assertEquals(1000L, gms.minKiboxVersion)
        assertEquals(listOf("note one", "note two"), gms.notes)
        assertTrue(ModIndex.parse(validJson()).isEmpty())
    }

    @Test
    fun acceptsStringNotesAndDefaultName() {
        val components = ComponentIndex.parse(
            validJson(notes = "\"single note\"", name = "")
        )
        val gms = components.getValue("gms")
        assertEquals("gms", gms.name)
        assertEquals(listOf("single note"), gms.notes)
    }

    @Test
    fun ignoresMissingComponentsArray() {
        assertTrue(ComponentIndex.parse("""{"schema": 1, "mods": []}""").isEmpty())
    }

    @Test
    fun rejectsInvalidDocuments() {
        assertThrows(ModPackageException::class.java) { ComponentIndex.parse("{broken") }
        assertThrows(ModPackageException::class.java) {
            ComponentIndex.parse(validJson().replace("\"schema\": 1", "\"schema\": 2"))
        }
        assertThrows(ModPackageException::class.java) {
            ComponentIndex.parse(validJson(url = "http://example.com/gms.kzip"))
        }
        assertThrows(ModPackageException::class.java) {
            ComponentIndex.parse(validJson(sha256 = "not-a-sha"))
        }
        assertThrows(ModPackageException::class.java) {
            ComponentIndex.parse(validJson().replace("\"size\": 23456789", "\"size\": 0"))
        }
        assertThrows(ModPackageException::class.java) {
            ComponentIndex.parse(validJson().replace("\"id\": \"gms\"", "\"id\": \"GMS!\""))
        }
    }

    @Test
    fun manifestParserValidatesApksAndFiles() {
        val apkHash = "a".repeat(64)
        val json = """
            {
              "schema": 1, "id": "gms", "name": "microG",
              "versionCode": 252432038, "versionName": "0.3.19.252432",
              "minKiboxVersion": 1000,
              "apks": [
                {"package": "com.google.android.gms", "file": "apks/gmscore.apk", "sha256": "$apkHash", "versionName": "0.3.19.252432"}
              ],
              "files": {
                "apks/gmscore.apk": "$apkHash",
                "LICENSE": "${"b".repeat(64)}"
              }
            }
        """.trimIndent()
        val manifest = ComponentManifestParser.parse(json)
        assertEquals("com.google.android.gms", manifest.apks.single().packageName)
        assertEquals("0.3.19.252432", manifest.apks.single().versionName)
        assertEquals(2, manifest.files.size)
        assertThrows(ModPackageException::class.java) {
            ComponentManifestParser.parse(
                json.replace(
                    "\"sha256\": \"$apkHash\", \"versionName\": \"0.3.19.252432\"",
                    "\"sha256\": \"$apkHash\", \"versionName\": \"\"",
                ),
            )
        }
        assertThrows(ModPackageException::class.java) {
            ComponentManifestParser.parse(json.replace("\"file\": \"apks/gmscore.apk\"", "\"file\": \"../gms.apk\""))
        }
        assertThrows(ModPackageException::class.java) {
            ComponentManifestParser.parse(json.replace("\"sha256\": \"$apkHash\"", "\"sha256\": \"${"d".repeat(64)}\""))
        }
        assertThrows(ModPackageException::class.java) {
            ComponentManifestParser.parse(json.replace("\"apks\": [", "\"apks\": [], \"ignored\": ["))
        }
    }

    @Test
    fun storePicksHighestValidExtractedVersion() {
        val filesDir = temp.newFolder("files")
        val store = ComponentStore(filesDir)
        val apkHash = "a".repeat(64)
        val manifest = """
            {
              "schema": 1, "id": "gms", "name": "microG",
              "versionCode": 2, "versionName": "2", "minKiboxVersion": 1000,
              "apks": [
                {"package": "com.google.android.gms", "file": "apks/gmscore.apk", "sha256": "$apkHash"}
              ],
              "files": {"apks/gmscore.apk": "$apkHash"}
            }
        """.trimIndent()
        val old = File(filesDir, "components/gms/1").apply { mkdirs() }
        File(old, "component.json").writeText(manifest.replace("\"versionCode\": 2", "\"versionCode\": 1"))
        val current = File(filesDir, "components/gms/2").apply { mkdirs() }
        File(current, "component.json").writeText(manifest)
        val active = store.activeComponent("gms")
        assertNotNull(active)
        assertEquals(2L, active!!.manifest.versionCode)
        assertEquals(current, active.directory)
        assertNull(store.activeComponent("missing"))
        assertTrue(store.readAll(listOf("gms", "missing")).keys == setOf("gms"))
    }
}
