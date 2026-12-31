package aeeL.kibox.mods

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException

/** File integrity helpers for mod packages before native or dex loading. */
internal object ModFiles {
    private const val HEX = "0123456789abcdef"

    fun sha256(file: File): String? = try {
        if (!file.isFile) {
            null
        } else {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) {
                        break
                    }
                    digest.update(buffer, 0, read)
                }
            }
            val bytes = digest.digest()
            val builder = StringBuilder(bytes.size * 2)
            for (byte in bytes) {
                val value = byte.toInt() and 0xff
                builder.append(HEX[value ushr 4]).append(HEX[value and 0x0f])
            }
            builder.toString()
        }
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    } catch (e: NoSuchAlgorithmException) {
        null
    }

    fun verify(file: File, expectedSha256: String): Boolean = sha256(file) == expectedSha256
}
