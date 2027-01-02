package aeeL.kibox.container

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceCopierPathsTest {
    @Test
    fun defaultSpaceSkipsVmDataAndHostCachesAsSource() {
        val (excluded, protectedPaths) = externalSpaceTreePaths(0, 1)
        assertEquals(DEFAULT_SPACE_HOST_PATHS, excluded)
        assertTrue("kibox" in excluded)
        assertTrue("files/packages" in excluded)
        assertTrue("files/components" in excluded)
        assertTrue("files/logs" in excluded)
        assertTrue("files/spaces" in excluded)
        assertTrue(protectedPaths.isEmpty())
    }

    @Test
    fun extraSpaceCopiesItsWholeExternalTree() {
        val (excluded, protectedPaths) = externalSpaceTreePaths(1, 2)
        assertTrue(excluded.isEmpty())
        assertTrue(protectedPaths.isEmpty())
    }

    @Test
    fun defaultTargetProtectsVmDataWhenCopyingFromExtraSpace() {
        val (excluded, protectedPaths) = externalSpaceTreePaths(2, 0)
        assertFalse("kibox" in excluded)
        assertTrue("kibox" in protectedPaths)
        assertTrue("files/packages" in protectedPaths)
        assertEquals(protectedPaths, DEFAULT_SPACE_HOST_PATHS)
    }
}
