package aeeL.kibox.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiLogicTest {
    @Test fun playTimeSplits() {
        assertEquals(Triple(1L, 2L, 3L), playParts((1440L + 120 + 3) * 60_000))
        assertEquals(Triple(0L, 0L, 0L), playParts(-5L))
    }

    @Test fun namesBecomeInitialsAndResourceNames() {
        assertEquals("SW", initials("Stick War: Legacy"))
        assertEquals("banner_stick_war", resourceName("banner_", "Stick-War"))
    }

    @Test fun stepsStayOnGrid() {
        assertEquals(9, stepUp(7, 1, 10, 4))
        assertEquals(10, stepUp(9, 1, 10, 4))
        assertEquals(9, stepDown(10, 1, 10, 4))
        assertEquals(1, stepDown(1, 1, 10, 4))
    }

    @Test fun downloadsDoNotBlockTheScreen() {
        val game = GameCard("a", "A", "p", true, PackageState.Downloading())
        assertTrue(blocksScreen(KiboxUiState(busy = true)))
        assertFalse(blocksScreen(KiboxUiState(busy = true, games = listOf(game))))
        assertFalse(blocksScreen(KiboxUiState()))
    }
}
