package com.anonymousx97.ophis.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
class BackupCryptoTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun roundTrip_largeStreamingPayload_matchesExactly() {
        val file = File(tmp.root, "test.json.aes")
        val payload = "{\"data\":\"" + "A".repeat(200_000) + "\"}"
        BackupCrypto.encryptToFile(file, "hunter2!".toCharArray(), iterations = 10_000) { out ->
            out.write(payload.toByteArray(Charsets.UTF_8))
        }
        val text = file.readText(Charsets.UTF_8)
        assertTrue(text.startsWith("{\"format\":\"ophis-backup\""))
        assertTrue(text.contains("\"kdf\":\"PBKDF2-HMAC-SHA256\""))
        assertTrue(text.endsWith("\"}"))
        assertFalse(text.contains("AAAAAA"))

        val decrypted = BackupCrypto.decryptFromFile(file, "hunter2!".toCharArray()) { inp ->
            val baos = ByteArrayOutputStream()
            inp.copyTo(baos)
            baos.toString("UTF-8")
        }
        assertEquals(payload, decrypted)
    }

    @Test
    fun wrongPassword_throwsBackupAuthException() {
        val file = File(tmp.root, "pw.json.aes")
        BackupCrypto.encryptToFile(file, "correct-pw".toCharArray(), iterations = 10_000) { out ->
            out.write("{\"schema\":1}".toByteArray(Charsets.UTF_8))
        }
        try {
            BackupCrypto.decryptFromFile(file, "wrong-pw".toCharArray()) { inp ->
                inp.readBytes()
            }
            fail("Expected BackupAuthException")
        } catch (_: BackupAuthException) {
            // expected
        }
    }

    @Test
    fun tamperedHeader_failsAadAuthentication() {
        val file = File(tmp.root, "tampered.json.aes")
        BackupCrypto.encryptToFile(file, "secret".toCharArray(), iterations = 10_000) { out ->
            out.write("{\"schema\":1}".toByteArray(Charsets.UTF_8))
        }
        val modified = file.readText(Charsets.UTF_8).replace("\"iter\":10000", "\"iter\":10001")
        file.writeText(modified, Charsets.UTF_8)
        try {
            BackupCrypto.decryptFromFile(file, "secret".toCharArray()) { inp ->
                inp.readBytes()
            }
            fail("Expected BackupAuthException on tampered header")
        } catch (_: BackupAuthException) {
            // expected
        }
    }

    @Test
    fun pbkdf2HmacSha256_matchesKnownVector() {
        val dk = BackupCrypto.pbkdf2HmacSha256(
            password = "password".toCharArray(),
            salt = "salt".toByteArray(Charsets.UTF_8),
            iterations = 2,
            dkLen = 32
        )
        val expectedHex = "ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43"
        assertEquals(expectedHex, dk.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun buildBackupFileName_containsSanitizedAppVersionAndJsonAesExtension() {
        val name = buildBackupFileName("Ophis Bot", "1.2.3-dev", 1_767_012_000_000L)
        assertTrue(name.startsWith("Ophis-Bot-v1.2.3-dev-"))
        assertTrue(name.endsWith(".json.aes"))
    }

    @Test
    fun streamBase64AndHash_roundTripsChunkedBytes() {
        val raw = ByteArray(120_005) { (it * 31).toByte() }
        val jsonBuf = StringBuilder()
        val writer = object : java.io.Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) { jsonBuf.append(cbuf, off, len) }
            override fun flush() {}
            override fun close() {}
        }
        writer.write('"'.code)
        val (exportSha, exportSize) = BackupIo.streamBase64AndHash(raw.inputStream(), writer)
        writer.write('"'.code)
        assertEquals(raw.size.toLong(), exportSize)

        val decoded = ByteArrayOutputStream()
        val jr = StreamingJsonReader(java.io.BufferedReader(java.io.StringReader(jsonBuf.toString())))
        val (importSha, importSize) = jr.streamBase64String { bytes, len ->
            decoded.write(bytes, 0, len)
        }
        assertEquals(exportSha, importSha)
        assertEquals(exportSize, importSize)
        assertArrayEquals(raw, decoded.toByteArray())
    }
}
