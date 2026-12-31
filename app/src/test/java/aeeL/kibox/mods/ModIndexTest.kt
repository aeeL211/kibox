package aeeL.kibox.mods

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModIndexTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val shaA = "a".repeat(64)
    private val shaSwlHash = "b".repeat(64)

    private fun validJson(
        urlA: String = "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/packages/boku-1500.kmod",
        shaSwl: String = shaSwlHash,
    ): String = """
        {
          "schema": 1,
          "mods": [
            {
              "id": "boku", "game": "com.pixticle.bokuboku",
              "versionCode": 1500, "versionName": "1.5",
              "url": "$urlA", "size": 327885, "sha256": "$shaA",
              "minKiboxVersion": 1000, "notes": "first"
            },
            {
              "id": "swl", "game": "com.maxgames.stickwarlegacy",
              "versionCode": 1100, "versionName": "1.1",
              "url": "https://raw.githubusercontent.com/aeeL211/kibox-mods/main/packages/swl-1100.kmod",
              "size": 47600, "sha256": "$shaSwl", "minKiboxVersion": 1000
            }
          ],
          "components": []
        }
    """.trimIndent()

    @Test
    fun parsesModsAndIgnoresComponents() {
        val index = ModIndex.parse(validJson())
        assertEquals(setOf("boku", "swl"), index.keys)
        val boku = index.getValue("boku")
        assertEquals("com.pixticle.bokuboku", boku.game)
        assertEquals(1500L, boku.versionCode)
        assertEquals("1.5", boku.versionName)
        assertEquals(327885L, boku.size)
        assertEquals(shaA, boku.sha256)
        assertEquals(1000L, boku.minKiboxVersion)
        assertEquals("first", boku.notes)
        assertEquals("", index.getValue("swl").notes)
    }

    @Test
    fun rejectsInvalidDocuments() {
        assertThrows(ModPackageException::class.java) { ModIndex.parse("{broken") }
        assertThrows(ModPackageException::class.java) {
            ModIndex.parse(validJson().replace("\"schema\": 1", "\"schema\": 2"))
        }
        assertThrows(ModPackageException::class.java) {
            ModIndex.parse(validJson(urlA = "http://example.com/boku.kmod"))
        }
        assertThrows(ModPackageException::class.java) {
            ModIndex.parse(validJson(shaSwl = "not-a-sha"))
        }
        assertThrows(ModPackageException::class.java) {
            ModIndex.parse(validJson().replace("\"size\": 47600", "\"size\": 0"))
        }
        assertThrows(ModPackageException::class.java) {
            ModIndex.parse(validJson().replace("\"id\": \"swl\"", "\"id\": \"boku\""))
        }
    }

    @Test
    fun cachedIndexRoundTripsThroughDisk() {
        val store = ModIndexStore(temp.newFolder("files"))
        assertNull(store.readCachedText())
        val text = validJson()
        assertEquals(true, store.writeCachedText(text))
        assertEquals(text, store.readCachedText())
    }
}
