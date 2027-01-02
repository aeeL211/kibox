package aeeL.kibox.mods

import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.ServerSocket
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

class ModPackageManagerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val nativePath = "lib/arm64-v8a/libswlmod.so"
    private val nativeBytes = "fake-native".toByteArray()
    private val assetPath = "assets/fonts/itim.ttf"
    private val assetBytes = "fake-font".toByteArray()

    private fun manifest(
        id: String = "swl",
        game: String = "com.maxgames.stickwarlegacy",
        versionCode: Long = 1100,
        nativeHash: String = sha256(nativeBytes),
        extraHash: String? = sha256(assetBytes),
        includeExtraInFiles: Boolean = true,
    ): String {
        val files = StringBuilder()
        files.append("\"$nativePath\": \"$nativeHash\"")
        if (extraHash != null && includeExtraInFiles) {
            files.append(", \"$assetPath\": \"$extraHash\"")
        }
        return """
            {
              "schema": 1, "id": "$id", "name": "Test Mod", "game": "$game",
              "versionCode": $versionCode, "versionName": "1.1",
              "minKiboxVersion": 1000, "abi": "arm64-v8a",
              "native": "$nativePath", "dex": null,
              "settings": [
                {"type": "toggle", "key": "free_iap", "label": "Free IAP", "default": true}
              ],
              "files": {$files}
            }
        """.trimIndent()
    }

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun buildZip(
        target: File,
        entries: Map<String, ByteArray>,
    ): File {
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
        versionCode: Long = 1100,
        manifestJson: String = manifest(versionCode = versionCode),
        includeAsset: Boolean = true,
    ): File {
        val entries = LinkedHashMap<String, ByteArray>()
        entries["mod.json"] = manifestJson.toByteArray()
        entries[nativePath] = nativeBytes
        if (includeAsset) entries[assetPath] = assetBytes
        return buildZip(File(root, "swl-$versionCode.kmod"), entries)
    }

    private fun infoFor(archive: File, versionCode: Long = 1100) = ModPackageInfo(
        id = "swl",
        game = "com.maxgames.stickwarlegacy",
        versionCode = versionCode,
        versionName = "1.1",
        url = "https://example.invalid/${archive.name}",
        size = archive.length(),
        sha256 = sha256(archive.readBytes()),
        minKiboxVersion = 1000,
    )

    private fun manager(
        filesDir: File,
        cacheDir: File,
        packagesDir: File = File(filesDir, "packages"),
        mirrorDir: File? = null,
    ) = ModPackageManager(filesDir, cacheDir, packagesDir, mirrorDir)

    @Test
    fun extractsAndActivatesValidPackage() {
        val filesDir = temp.newFolder("files")
        val cacheDir = temp.newFolder("cache")
        val root = temp.newFolder("work")
        val archive = validArchive(root)
        val manager = manager(filesDir, cacheDir)

        manager.extractAndActivate(infoFor(archive), archive)

        val installed = ModStore(filesDir, cacheDir).activePackage("swl")
        assertEquals(1100L, installed?.manifest?.versionCode)
        assertTrue(File(installed!!.directory, assetPath).isFile)
        assertEquals("fake-native", File(installed.directory, nativePath).readText())

        val nextArchive = validArchive(
            root, versionCode = 1200,
            manifestJson = manifest(versionCode = 1200),
        )
        manager.extractAndActivate(infoFor(nextArchive, 1200), nextArchive)
        val updated = ModStore(filesDir, cacheDir).activePackage("swl")
        assertEquals(1200L, updated?.manifest?.versionCode)
        assertFalse(installed.directory.exists())
    }

    @Test
    fun rejectsCorruptOrUnexpectedPackages() {
        val filesDir = temp.newFolder("files")
        val cacheDir = temp.newFolder("cache")
        val root = temp.newFolder("work")
        val manager = manager(filesDir, cacheDir)

        val badHash = validArchive(root, versionCode = 1200, manifestJson = manifest(
            versionCode = 1200, nativeHash = "0".repeat(64),
        ))
        assertThrows(ModPackageException::class.java) {
            manager.extractAndActivate(infoFor(badHash, 1200), badHash)
        }
        assertNull(ModStore(filesDir, cacheDir).activePackage("swl"))

        val extra = validArchive(
            root, versionCode = 1300,
            manifestJson = manifest(versionCode = 1300, includeExtraInFiles = false),
            includeAsset = true,
        )
        assertThrows(ModPackageException::class.java) {
            manager.extractAndActivate(infoFor(extra, 1300), extra)
        }

        val mismatch = validArchive(root, versionCode = 1400)
        assertThrows(ModPackageException::class.java) {
            manager.extractAndActivate(infoFor(mismatch, 1400).copy(versionCode = 1499), mismatch)
        }

        val slip = buildZip(
            File(root, "slip.kmod"),
            mapOf("mod.json" to manifest(versionCode = 1500).toByteArray(), "../evil" to byteArrayOf(1)),
        )
        assertThrows(ModPackageException::class.java) {
            manager.extractAndActivate(infoFor(slip, 1500), slip)
        }
        assertFalse(File(filesDir, "evil").exists())
    }

    @Test
    fun findsCachedArchiveInPackagesOrMirrorAndVerifiesHash() {
        val filesDir = temp.newFolder("files")
        val cacheDir = temp.newFolder("cache")
        val packagesDir = File(filesDir, "packages")
        val mirrorDir = temp.newFolder("mirror")
        val root = temp.newFolder("work")
        val archive = validArchive(root)
        val info = infoFor(archive)
        val manager = manager(filesDir, cacheDir, packagesDir, mirrorDir)

        assertNull(manager.findCached(info))
        val mirrorCopy = File(mirrorDir, "swl-1100.kmod")
        archive.copyTo(mirrorCopy, overwrite = true)
        assertEquals(mirrorCopy, manager.findCached(info))

        mirrorCopy.writeBytes(byteArrayOf(1, 2, 3))
        val primaryCopy = File(packagesDir, "swl-1100.kmod")
        archive.copyTo(primaryCopy, overwrite = true)
        assertEquals(primaryCopy, manager.findCached(info))

        primaryCopy.writeBytes(byteArrayOf(4, 5))
        assertNull(manager.findCached(info))
    }

    private fun servePackage(server: ServerSocket, responses: Int, body: ByteArray): Thread =
        Thread {
            repeat(responses) {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    socket.getOutputStream().apply {
                        write(
                            ("HTTP/1.1 200 OK\r\n" +
                                "Content-Length: ${body.size}\r\n" +
                                "Connection: close\r\n\r\n").toByteArray()
                        )
                        write(body)
                        flush()
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

    @Test
    fun retriesWithRefreshedIndexWhenPackageChanged() {
        val filesDir = temp.newFolder("files")
        val cacheDir = temp.newFolder("cache")
        val root = temp.newFolder("work")
        val archive = validArchive(root)
        val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
        val thread = servePackage(server, 2, archive.readBytes())
        try {
            val url = "http://127.0.0.1:${server.localPort}/swl-1100.kmod"
            val fresh = infoFor(archive).copy(url = url)
            val stale = fresh.copy(size = archive.length() - 1)
            var refreshCalls = 0
            runBlocking {
                manager(filesDir, cacheDir).install(
                    stale,
                    onState = {},
                    refreshInfo = {
                        refreshCalls++
                        fresh
                    },
                )
            }
            assertEquals(1, refreshCalls)
            val installed = ModStore(filesDir, cacheDir).activePackage("swl")
            assertEquals(1100L, installed?.manifest?.versionCode)
        } finally {
            server.close()
            thread.join(3000)
        }
    }

    @Test
    fun removeDeletesExtractedStateAndCachedArchives() {
        val filesDir = temp.newFolder("files")
        val cacheDir = temp.newFolder("cache")
        val packagesDir = File(filesDir, "packages")
        val mirrorDir = temp.newFolder("mirror")
        val root = temp.newFolder("work")
        val archive = validArchive(root)
        val manager = manager(filesDir, cacheDir, packagesDir, mirrorDir)
        manager.extractAndActivate(infoFor(archive), archive)
        val store = ModStore(filesDir, cacheDir)
        store.setEnabled("swl", 0, true)
        store.setSetting("swl", 0, "free_iap", "0")
        val primaryCopy = File(packagesDir, "swl-1100.kmod")
        archive.copyTo(primaryCopy, overwrite = true)
        val mirrorCopy = File(mirrorDir, "swl-1100.kmod")
        archive.copyTo(mirrorCopy, overwrite = true)
        val other = File(mirrorDir, "boku-1500.kmod")
        other.writeText("keep")

        manager.remove("swl")

        assertNull(store.activePackage("swl"))
        assertFalse(File(filesDir, "mods/swl").exists())
        assertFalse(File(filesDir, "mod_state/swl").exists())
        assertFalse(primaryCopy.exists())
        assertFalse(mirrorCopy.exists())
        assertTrue(other.exists())
    }

    @Test
    fun prunesOldCachedArchivesAfterTwoDays() {
        val filesDir = temp.newFolder("files")
        val cacheDir = temp.newFolder("cache")
        val packagesDir = File(filesDir, "packages").apply { mkdirs() }
        val mirrorDir = temp.newFolder("mirror")
        val root = temp.newFolder("work")
        val manager = manager(filesDir, cacheDir, packagesDir, mirrorDir)
        val oldArchive = validArchive(root, versionCode = 1100)
        manager.extractAndActivate(infoFor(oldArchive, 1100), oldArchive)
        val newArchive = validArchive(
            root,
            versionCode = 1200,
            manifestJson = manifest(versionCode = 1200),
        )
        val info = infoFor(newArchive, 1200)
        manager.extractAndActivate(info, newArchive)
        val active = ModStore(filesDir, cacheDir).activePackage("swl")!!
        val primaryOld = File(packagesDir, "swl-1100.kmod").apply { writeText("old") }
        val mirrorOld = File(mirrorDir, "swl-1100.kmod").apply { writeText("old") }
        val primaryNew = File(packagesDir, "swl-1200.kmod").apply { writeText("new") }
        val mirrorNew = File(mirrorDir, "swl-1200.kmod").apply { writeText("new") }
        val newer = File(packagesDir, "swl-1300.kmod").apply { writeText("newer") }
        val dayMs = 24L * 60 * 60 * 1000

        assertTrue(active.directory.setLastModified(System.currentTimeMillis() - dayMs))
        runBlocking { manager.restoreCached(mapOf("swl" to info)) }
        assertTrue(primaryOld.exists())
        assertTrue(mirrorOld.exists())

        assertTrue(active.directory.setLastModified(System.currentTimeMillis() - 3 * dayMs))
        runBlocking { manager.restoreCached(mapOf("swl" to info)) }
        assertFalse(primaryOld.exists())
        assertFalse(mirrorOld.exists())
        assertTrue(primaryNew.exists())
        assertTrue(mirrorNew.exists())
        assertTrue(newer.exists())
    }

    @Test
    fun restoreCachedExtractsWithoutNetwork() {
        val filesDir = temp.newFolder("files")
        val cacheDir = temp.newFolder("cache")
        val mirrorDir = temp.newFolder("mirror")
        val root = temp.newFolder("work")
        val archive = validArchive(root)
        val info = infoFor(archive)
        archive.copyTo(File(mirrorDir, archive.name), overwrite = true)
        val manager = manager(filesDir, cacheDir, File(filesDir, "packages"), mirrorDir)

        assertNull(ModStore(filesDir, cacheDir).activePackage("swl"))
        runBlocking { manager.restoreCached(mapOf("swl" to info)) }
        val restored = ModStore(filesDir, cacheDir).activePackage("swl")
        assertEquals(1100L, restored?.manifest?.versionCode)
        assertTrue(File(restored!!.directory, assetPath).isFile)
    }
}
