package aeeL.kibox.components

import aeeL.kibox.mods.ModPackageException
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ComponentPackageManagerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val apkPath = "apks/gmscore.apk"
    private val apkBytes = "fake-gms-apk".toByteArray()
    private val licensePath = "LICENSE"
    private val licenseBytes = "apache".toByteArray()
    private val noticePath = "NOTICE"
    private val noticeBytes = "notice".toByteArray()

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun manifest(
        id: String = "gms",
        versionCode: Long = 252432038,
        apkBytes: ByteArray = this.apkBytes,
        files: Map<String, ByteArray> = linkedMapOf(
            apkPath to apkBytes,
            licensePath to licenseBytes,
            noticePath to noticeBytes,
        ),
        apkHashOverride: String? = null,
    ): String {
        val fileEntries = files.entries.joinToString(", ") { (path, data) ->
            "\"$path\": \"${sha256(data)}\""
        }
        return """
            {
              "schema": 1, "id": "$id", "name": "microG (Play Games)",
              "versionCode": $versionCode, "versionName": "0.3.19.252432",
              "minKiboxVersion": 1000,
              "apks": [
                {
                  "package": "com.google.android.gms",
                  "file": "$apkPath",
                  "sha256": "${apkHashOverride ?: sha256(apkBytes)}"
                }
              ],
              "files": {$fileEntries}
            }
        """.trimIndent()
    }

    private fun buildZip(target: File, entries: Map<String, ByteArray>): File {
        target.parentFile.mkdirs()
        ZipOutputStream(FileOutputStream(target)).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return target
    }

    private fun validArchive(
        root: File,
        versionCode: Long = 252432038,
        manifestJson: String = manifest(versionCode = versionCode),
        includeNotice: Boolean = true,
    ): File {
        val entries = LinkedHashMap<String, ByteArray>()
        entries["component.json"] = manifestJson.toByteArray()
        entries[apkPath] = apkBytes
        entries[licensePath] = licenseBytes
        if (includeNotice) entries[noticePath] = noticeBytes
        return buildZip(File(root, "gms-$versionCode.kzip"), entries)
    }

    private fun infoFor(archive: File, versionCode: Long = 252432038) =
        ComponentPackageInfo(
            id = "gms",
            name = "microG (Play Games)",
            description = "Google layer",
            versionCode = versionCode,
            versionName = "0.3.19.252432",
            url = "https://example.invalid/${archive.name}",
            size = archive.length(),
            sha256 = sha256(archive.readBytes()),
            minKiboxVersion = 1000,
            notes = listOf("note"),
        )

    private fun manager(
        filesDir: File,
        packagesDir: File = File(filesDir, "packages"),
        mirrorDir: File? = null,
    ) = ComponentPackageManager(filesDir, packagesDir, mirrorDir)

    @Test
    fun extractsAndActivatesValidPackage() {
        val filesDir = temp.newFolder("files")
        val root = temp.newFolder("work")
        val archive = validArchive(root)
        val manager = manager(filesDir)

        manager.extractAndActivate(infoFor(archive), archive)

        val active = ComponentStore(filesDir).activeComponent("gms")
        assertEquals(252432038L, active?.manifest?.versionCode)
        assertEquals("fake-gms-apk", File(active!!.directory, apkPath).readText())
        assertTrue(File(active.directory, licensePath).isFile)
        assertTrue(File(active.directory, "component.json").isFile)

        val nextArchive = validArchive(
            root,
            versionCode = 252432039,
            manifestJson = manifest(versionCode = 252432039),
        )
        manager.extractAndActivate(infoFor(nextArchive, 252432039), nextArchive)
        val updated = ComponentStore(filesDir).activeComponent("gms")
        assertEquals(252432039L, updated?.manifest?.versionCode)
        assertFalse(active.directory.exists())
    }

    @Test
    fun rejectsCorruptOrUnexpectedPackages() {
        val filesDir = temp.newFolder("files")
        val root = temp.newFolder("work")
        val manager = manager(filesDir)

        val badHash = validArchive(
            root,
            versionCode = 1,
            manifestJson = manifest(versionCode = 1, apkHashOverride = "0".repeat(64)),
        )
        assertThrows(ModPackageException::class.java) {
            manager.extractAndActivate(infoFor(badHash, 1), badHash)
        }
        assertNull(ComponentStore(filesDir).activeComponent("gms"))

        val extra = validArchive(
            root,
            versionCode = 2,
            manifestJson = manifest(
                versionCode = 2,
                files = linkedMapOf(apkPath to apkBytes),
            ),
        )
        assertThrows(ModPackageException::class.java) {
            manager.extractAndActivate(infoFor(extra, 2), extra)
        }

        val missing = validArchive(root, versionCode = 3, includeNotice = false)
        assertThrows(ModPackageException::class.java) {
            manager.extractAndActivate(infoFor(missing, 3), missing)
        }

        val mismatch = validArchive(root, versionCode = 4)
        assertThrows(ModPackageException::class.java) {
            manager.extractAndActivate(infoFor(mismatch, 5), mismatch)
        }

        val slip = buildZip(
            File(root, "slip.kzip"),
            mapOf(
                "component.json" to manifest(versionCode = 6).toByteArray(),
                "../evil" to byteArrayOf(1),
            ),
        )
        assertThrows(ModPackageException::class.java) {
            manager.extractAndActivate(infoFor(slip, 6), slip)
        }
        assertFalse(File(filesDir, "evil").exists())
    }

    @Test
    fun findsCachedArchiveInPackagesOrMirrorAndVerifiesHash() {
        val filesDir = temp.newFolder("files")
        val packagesDir = File(filesDir, "packages")
        val mirrorDir = temp.newFolder("mirror")
        val root = temp.newFolder("work")
        val archive = validArchive(root)
        val info = infoFor(archive)
        val manager = manager(filesDir, packagesDir, mirrorDir)

        assertNull(manager.findCached(info))
        val mirrorCopy = File(mirrorDir, "gms-252432038.kzip")
        archive.copyTo(mirrorCopy, overwrite = true)
        assertEquals(mirrorCopy, manager.findCached(info))

        mirrorCopy.writeBytes(byteArrayOf(1, 2, 3))
        val primaryCopy = File(packagesDir, "gms-252432038.kzip")
        archive.copyTo(primaryCopy, overwrite = true)
        assertEquals(primaryCopy, manager.findCached(info))

        primaryCopy.writeBytes(byteArrayOf(4, 5))
        assertNull(manager.findCached(info))
    }

    @Test
    fun findsAndInstallsManualUpdateArchive() {
        val filesDir = temp.newFolder("files")
        val packagesDir = File(filesDir, "packages").apply { mkdirs() }
        val root = temp.newFolder("work")
        val manager = manager(filesDir, packagesDir)
        val older = validArchive(root, versionCode = 252432038)
        val newer = validArchive(
            root,
            versionCode = 252432040,
            manifestJson = manifest(versionCode = 252432040),
        )
        assertNull(manager.findLocalUpdate("gms", 252432038))

        older.copyTo(File(packagesDir, older.name), overwrite = true)
        newer.copyTo(File(packagesDir, newer.name), overwrite = true)
        File(packagesDir, "gms-252432099.kzip.tmp").writeText("temp")
        File(packagesDir, "gms-abc.kzip").writeText("other")
        File(packagesDir, "other-252432099.kzip").writeText("other")

        val update = manager.findLocalUpdate("gms", 252432038)
        assertEquals(newer.name, update?.archive?.name)
        assertEquals(252432040L, update?.versionCode)
        assertNull(manager.findLocalUpdate("gms", 252432040))

        val info = manager.localUpdateInfo("gms", update!!.archive)
        assertEquals(252432040L, info.versionCode)
        assertEquals("0.3.19.252432", info.versionName)
        manager.extractAndActivate(info, update.archive)
        assertEquals(
            252432040L,
            ComponentStore(filesDir).activeComponent("gms")?.manifest?.versionCode,
        )

        val mismatch = newer.copyTo(File(packagesDir, "gms-252432041.kzip"), overwrite = true)
        assertThrows(ModPackageException::class.java) {
            manager.localUpdateInfo("gms", mismatch)
        }
        val wrongId = older.copyTo(File(packagesDir, "other-252432039.kzip"), overwrite = true)
        assertThrows(ModPackageException::class.java) {
            manager.localUpdateInfo("gms", wrongId)
        }
    }

    @Test
    fun prunesOldCachedArchivesAfterTwoDays() {
        val filesDir = temp.newFolder("files")
        val packagesDir = File(filesDir, "packages").apply { mkdirs() }
        val mirrorDir = temp.newFolder("mirror")
        val root = temp.newFolder("work")
        val manager = manager(filesDir, packagesDir, mirrorDir)
        val oldArchive = validArchive(root, versionCode = 252432038)
        manager.extractAndActivate(infoFor(oldArchive, 252432038), oldArchive)
        val newArchive = validArchive(
            root,
            versionCode = 252432039,
            manifestJson = manifest(versionCode = 252432039),
        )
        val info = infoFor(newArchive, 252432039)
        manager.extractAndActivate(info, newArchive)
        val active = ComponentStore(filesDir).activeComponent("gms")!!
        val primaryOld = File(packagesDir, "gms-252432038.kzip").apply { writeText("old") }
        val mirrorOld = File(mirrorDir, "gms-252432038.kzip").apply { writeText("old") }
        val primaryNew = File(packagesDir, "gms-252432039.kzip").apply { writeText("new") }
        val mirrorNew = File(mirrorDir, "gms-252432039.kzip").apply { writeText("new") }
        val newer = File(packagesDir, "gms-252432040.kzip").apply { writeText("newer") }
        val dayMs = 24L * 60 * 60 * 1000

        assertTrue(active.directory.setLastModified(System.currentTimeMillis() - dayMs))
        runBlocking { manager.restoreCached(mapOf("gms" to info)) }
        assertTrue(primaryOld.exists())
        assertTrue(mirrorOld.exists())

        assertTrue(active.directory.setLastModified(System.currentTimeMillis() - 3 * dayMs))
        runBlocking { manager.restoreCached(mapOf("gms" to info)) }
        assertFalse(primaryOld.exists())
        assertFalse(mirrorOld.exists())
        assertTrue(primaryNew.exists())
        assertTrue(mirrorNew.exists())
        assertTrue(newer.exists())
    }

    @Test
    fun restoreCachedExtractsWithoutNetwork() {
        val filesDir = temp.newFolder("files")
        val mirrorDir = temp.newFolder("mirror")
        val root = temp.newFolder("work")
        val archive = validArchive(root)
        val info = infoFor(archive)
        archive.copyTo(File(mirrorDir, archive.name), overwrite = true)
        val manager = manager(filesDir, File(filesDir, "packages"), mirrorDir)

        assertNull(ComponentStore(filesDir).activeComponent("gms"))
        runBlocking { manager.restoreCached(mapOf("gms" to info)) }
        val restored = ComponentStore(filesDir).activeComponent("gms")
        assertEquals(252432038L, restored?.manifest?.versionCode)
        assertTrue(File(restored!!.directory, apkPath).isFile)
    }
}
