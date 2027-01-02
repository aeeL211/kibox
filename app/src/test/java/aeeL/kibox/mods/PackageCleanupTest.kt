package aeeL.kibox.mods

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PackageCleanupTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun legacyMirrorCleanupRemovesArchivesAndEmptyDir() {
        val dir = File(temp.root, "Kibox/packages")
        dir.mkdirs()
        File(dir, "gms-252432042.kzip").writeText("old")
        File(dir, "swl-1100.kmod").writeText("old")
        File(dir, "keep.txt").writeText("user file")

        cleanupLegacyMirror(dir)

        assertTrue(dir.isDirectory)
        assertFalse(File(dir, "gms-252432042.kzip").exists())
        assertFalse(File(dir, "swl-1100.kmod").exists())
        assertTrue(File(dir, "keep.txt").exists())

        File(dir, "keep.txt").delete()
        cleanupLegacyMirror(dir)
        assertFalse(dir.exists())
    }
}
