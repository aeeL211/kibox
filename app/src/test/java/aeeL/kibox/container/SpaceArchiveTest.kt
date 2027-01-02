package aeeL.kibox.container

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpaceArchiveTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val packageName = "com.example.game"

    private fun sourceTree(base: File, hostPaths: Set<String>): List<SpaceDataTree> = listOf(
        SpaceDataTree("data", File(base, "data")),
        SpaceDataTree("de", File(base, "de")),
        SpaceDataTree(
            "external",
            File(base, "external"),
            excludedPaths = hostPaths,
            protectedPaths = hostPaths,
        ),
    )

    private fun targetTree(base: File, hostPaths: Set<String>): List<SpaceDataTree> = listOf(
        SpaceDataTree("data", File(base, "data")),
        SpaceDataTree("de", File(base, "de")),
        SpaceDataTree(
            "external",
            File(base, "external"),
            protectedPaths = hostPaths,
        ),
    )

    @Test
    fun roundTripSkipsHostPathsAndReplacesTarget() {
        val hostPaths = setOf(
            "files/logs",
            "files/spaces",
            "files/packages",
            "files/components",
            "kibox",
        )
        val source = temp.newFolder("source")
        val data = File(source, "data")
        val de = File(source, "de")
        val external = File(source, "external")
        File(data, "files").apply { mkdirs() }
        File(data, "files/save.dat").writeText("save")
        assertTrue(File(data, "empty").mkdirs())
        de.mkdirs()
        File(de, "device.xml").writeText("device")
        File(external, "files").mkdirs()
        File(external, "files/state.json").writeText("state")
        File(external, "files/logs").mkdirs()
        File(external, "files/logs/log.txt").writeText("host log")
        File(external, "files/packages").mkdirs()
        File(external, "files/packages/boku.kmod").writeText("package")
        File(external, "kibox/data/user/0/other").mkdirs()
        File(external, "kibox/data/user/0/other/private.txt").writeText("private")
        File(external, ".kibox_space_import_stale").mkdirs()
        File(external, ".kibox_space_import_stale/junk.txt").writeText("junk")

        val bytes = ByteArrayOutputStream()
        val exported = exportSpaceArchive(
            packageName,
            sourceTree(source, hostPaths),
            bytes,
        )
        assertEquals(3, exported.files)

        val entries = HashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                }
            }
        }
        assertTrue(entries.containsKey("manifest.json"))
        assertEquals("save", entries["data/files/save.dat"])
        assertEquals("device", entries["de/device.xml"])
        assertEquals("state", entries["external/files/state.json"])
        assertTrue(entries.keys.none { it.startsWith("external/files/logs/") })
        assertTrue(entries.keys.none { it.startsWith("external/files/packages/") })
        assertTrue(entries.keys.none { it.startsWith("external/kibox/") })
        assertTrue(entries.keys.none { it.contains(".kibox_space_") })

        val target = temp.newFolder("target")
        File(target, "data").mkdirs()
        File(target, "data/old.txt").writeText("old")
        File(target, "external/files/packages").mkdirs()
        File(target, "external/files/packages/keep.kmod").writeText("host package")
        File(target, "external/files/oldgame.txt").writeText("old game")

        val imported = importSpaceArchive(
            packageName,
            targetTree(target, hostPaths),
            ByteArrayInputStream(bytes.toByteArray()),
        )
        assertEquals(3, imported.files)
        assertFalse(File(target, "data/old.txt").exists())
        assertEquals("save", File(target, "data/files/save.dat").readText())
        assertEquals("device", File(target, "de/device.xml").readText())
        assertFalse(File(target, "external/files/oldgame.txt").exists())
        assertEquals("state", File(target, "external/files/state.json").readText())
        assertEquals(
            "host package",
            File(target, "external/files/packages/keep.kmod").readText()
        )
        assertTrue(
            File(target, "external").listFiles()!!.none {
                it.name.startsWith(".kibox_space_import_")
            }
        )
    }

    @Test
    fun rejectsWrongPackageWithoutTouchingTarget() {
        val target = temp.newFolder("target")
        File(target, "data").mkdirs()
        File(target, "data/old.txt").writeText("old")
        val bytes = zipOf(
            "manifest.json" to manifest("com.other.game"),
            "data/new.txt" to "new".toByteArray(),
        )
        try {
            importSpaceArchive(
                packageName,
                targetTree(target, emptySet()),
                ByteArrayInputStream(bytes),
            )
            fail("expected InvalidArchiveException")
        } catch (expected: InvalidArchiveException) {
            // Expected.
        }
        assertEquals("old", File(target, "data/old.txt").readText())
        assertFalse(File(target, "data/new.txt").exists())
    }

    @Test
    fun rejectsTraversalAndRollsBackExtractedFiles() {
        val target = temp.newFolder("target")
        File(target, "data").mkdirs()
        File(target, "data/old.txt").writeText("old")
        val bytes = zipOf(
            "manifest.json" to manifest(),
            "data/new.txt" to "new".toByteArray(),
            "data/../escape.txt" to "escape".toByteArray(),
        )
        try {
            importSpaceArchive(
                packageName,
                targetTree(target, emptySet()),
                ByteArrayInputStream(bytes),
            )
            fail("expected InvalidArchiveException")
        } catch (expected: InvalidArchiveException) {
            // Expected.
        }
        assertEquals("old", File(target, "data/old.txt").readText())
        assertFalse(File(target, "data/new.txt").exists())
        assertFalse(File(target, "escape.txt").exists())
        assertFalse(File(temp.root, "escape.txt").exists())
    }

    @Test
    fun rejectsEntriesUnderProtectedHostPaths() {
        val hostPaths = setOf("files/logs")
        val target = temp.newFolder("target")
        File(target, "external/files/logs").mkdirs()
        File(target, "external/files/logs/host.txt").writeText("host")
        File(target, "external/files/old.txt").writeText("old")
        val bytes = zipOf(
            "manifest.json" to manifest(),
            "external/files/new.txt" to "new".toByteArray(),
            "external/files/logs/hack.txt" to "hack".toByteArray(),
        )
        try {
            importSpaceArchive(
                packageName,
                targetTree(target, hostPaths),
                ByteArrayInputStream(bytes),
            )
            fail("expected InvalidArchiveException")
        } catch (expected: InvalidArchiveException) {
            // Expected.
        }
        assertEquals("host", File(target, "external/files/logs/host.txt").readText())
        assertFalse(File(target, "external/files/logs/hack.txt").exists())
        assertEquals("old", File(target, "external/files/old.txt").readText())
        assertFalse(File(target, "external/files/new.txt").exists())
    }

    private fun manifest(packageName: String = this.packageName): ByteArray =
        """{"format":1,"packageName":"$packageName"}""".toByteArray(Charsets.UTF_8)

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) {
                    zip.write(data)
                }
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
