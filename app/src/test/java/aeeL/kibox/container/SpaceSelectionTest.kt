package aeeL.kibox.container

import org.junit.Assert.assertEquals
import org.junit.Test

class SpaceSelectionTest {

    private val default = SpaceInfo(0, "Default", isDefault = true)
    private val space1 = SpaceInfo(1, "Space 1", isDefault = false)
    private val space2 = SpaceInfo(2, "Space 2", isDefault = false)

    @Test
    fun keepsPreferredSpaceWhenItExists() {
        assertEquals(2, resolveSelectedSpaceId(2, listOf(space1, default, space2)))
    }

    @Test
    fun fallsBackToDefaultWhenPreferredSpaceIsGone() {
        assertEquals(0, resolveSelectedSpaceId(7, listOf(default, space1)))
    }

    @Test
    fun usesDefaultWhenNothingWasRemembered() {
        assertEquals(0, resolveSelectedSpaceId(null, listOf(space1, default)))
    }

    @Test
    fun fallsBackToFirstSpaceWhenDefaultIsMissing() {
        assertEquals(1, resolveSelectedSpaceId(9, listOf(space1, space2)))
    }

    @Test
    fun emptyListFallsBackToDefaultId() {
        assertEquals(0, resolveSelectedSpaceId(null, emptyList()))
    }
}
