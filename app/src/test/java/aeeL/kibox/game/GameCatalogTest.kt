package aeeL.kibox.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameCatalogTest {

    @Test
    fun catalogContainsTheSupportedGames() {
        assertEquals(listOf("boku", "swl"), GameCatalog.games.map { it.id })
        assertEquals(
            listOf("com.pixticle.bokuboku", "com.maxgames.stickwarlegacy"),
            GameCatalog.games.map { it.packageName }
        )
        assertEquals(listOf("Boku Boku", "Stick War: Legacy"), GameCatalog.games.map { it.displayName })
    }

    @Test
    fun entriesAreUnique() {
        assertEquals(GameCatalog.games.size, GameCatalog.games.map { it.id }.toSet().size)
        assertEquals(GameCatalog.games.size, GameCatalog.games.map { it.packageName }.toSet().size)
        assertEquals(GameCatalog.games.size, GameCatalog.games.map { it.modId }.toSet().size)
    }

    @Test
    fun lookupByIdAndPackage() {
        val boku = GameCatalog.byId("boku")
        assertNotNull(boku)
        assertEquals("com.pixticle.bokuboku", boku?.packageName)
        assertEquals("boku", boku?.modId)

        val swl = GameCatalog.byPackage("com.maxgames.stickwarlegacy")
        assertNotNull(swl)
        assertEquals("swl", swl?.id)
        assertEquals("Stick War: Legacy", swl?.displayName)
    }

    @Test
    fun unknownGamesAreNotResolved() {
        assertNull(GameCatalog.byId("bbr2"))
        assertNull(GameCatalog.byPackage("com.example.unknown"))
    }

    @Test
    fun everyGameHasAModId() {
        assertTrue(GameCatalog.games.all { it.modId.isNotBlank() })
        assertTrue(GameCatalog.games.all { it.id == it.modId })
    }
}
