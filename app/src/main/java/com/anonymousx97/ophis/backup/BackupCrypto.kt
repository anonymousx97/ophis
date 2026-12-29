package com.anonymousx97.ophis.backup

import android.util.Base64
import android.util.Base64InputStream
import android.util.Base64OutputStream
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.Arrays
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Streaming password-based backup encryption (`PBKDF2-HMAC-SHA256` + `AES-256-GCM`)
 * wrapping a gzipped JSON payload inside a `.json.aes` JSON envelope.
 *
 * - Pure-Kotlin PBKDF2 over `javax.crypto.Mac("HmacSHA256")` keeps API 24-36 identical.
 * - Cleartext envelope metadata is bound as GCM AAD so header tampering fails auth.
 * - Calls [Cipher.update]/[Cipher.doFinal] directly instead of `CipherInputStream` so
 *   `AEADBadTagException` is never silently swallowed on older Android builds.
 */
internal object BackupCrypto {
    const val FORMAT = "ophis-backup"
    const val VERSION = 1
    const val KDF = "PBKDF2-HMAC-SHA256"
    const val PAYLOAD_TYPE = "gzip+json"
    const val DEFAULT_ITERATIONS = 210_000
    const val MIN_ITERATIONS = 10_000
    const val MAX_ITERATIONS = 2_000_000
    const val SALT_BYTES = 16
    const val IV_BYTES = 12
    const val KEY_BYTES = 32
    const val GCM_TAG_BITS = 128
    const val IO_CHUNK_BYTES = 64 * 1024
    private const val MAX_HEADER_BYTES = 16 * 1024

    private val secureRandom = SecureRandom()

    fun encryptToFile(
        outputFile: File,
        password: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        writePlainJson: (OutputStream) -> Unit
    ) {
        if (password.isEmpty()) throw BackupException("Password is required")
        val salt = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)
        val iv = ByteArray(IV_BYTES).also(secureRandom::nextBytes)
        val keyBytes = pbkdf2HmacSha256(password, salt, iterations, KEY_BYTES)
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val aad = canonicalAad(FORMAT, VERSION, KDF, iterations, saltB64, ivB64, PAYLOAD_TYPE)

        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)

            val headerPrefix = buildString {
                append("{\"format\":\"").append(FORMAT).append('"')
                append(",\"v\":").append(VERSION)
                append(",\"kdf\":\"").append(KDF).append('"')
                append(",\"iter\":").append(iterations)
                append(",\"salt\":\"").append(saltB64).append('"')
                append(",\"iv\":\"").append(ivB64).append('"')
                append(",\"payload\":\"").append(PAYLOAD_TYPE).append('"')
                append(",\"ct\":\"")
            }.toByteArray(Charsets.UTF_8)

            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { fos ->
                fos.write(headerPrefix)
                val b64Out = Base64OutputStream(fos, Base64.NO_WRAP or Base64.NO_CLOSE)
                val gcmOut = AesGcmOutputStream(b64Out, cipher)
                val gzipOut = GZIPOutputStream(gcmOut, IO_CHUNK_BYTES)
                writePlainJson(gzipOut)
                gzipOut.finish()
                gzipOut.flush()
                gcmOut.finish()
                b64Out.flush()
                b64Out.close()
                fos.write("\"}".toByteArray(Charsets.UTF_8))
                fos.flush()
            }
        } catch (e: BackupException) {
            outputFile.delete()
            throw e
        } catch (e: Exception) {
            outputFile.delete()
            throw BackupException("Encryption failed: ${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            Arrays.fill(keyBytes, 0)
        }
    }

    /**
     * Streams decryption and gunzip from [inputFile] directly into [consumePlainJson].
     * Always drains ciphertext and runs `cipher.doFinal()` before returning so callers
     * can trust that the GCM tag verified even if [consumePlainJson] stopped early.
     */
    fun <T> decryptFromFile(
        inputFile: File,
        password: CharArray,
        consumePlainJson: (InputStream) -> T
    ): T {
        if (password.isEmpty()) throw BackupAuthException("Password is required")
        var keyBytes: ByteArray? = null
        try {
            FileInputStream(inputFile).use { rawIn ->
                val headerJson = readHeaderBeforeCt(rawIn)
                val header = parseAndValidateHeader(headerJson)
                val salt = decodeStrictB64(header.saltB64, SALT_BYTES)
                val iv = decodeStrictB64(header.ivB64, IV_BYTES)
                val aad = canonicalAad(
                    header.format, header.version, header.kdf, header.iterations,
                    header.saltB64, header.ivB64, header.payloadType
                )
                keyBytes = pbkdf2HmacSha256(password, salt, header.iterations, KEY_BYTES)

                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(aad)

                val ctQuoteStream = QuoteTerminatedInputStream(rawIn)
                val b64In = Base64InputStream(ctQuoteStream, Base64.NO_WRAP)
                val gcmIn = AesGcmDecryptInputStream(b64In, cipher)
                val result: T
                GZIPInputStream(gcmIn, IO_CHUNK_BYTES).use { gzipIn ->
                    result = consumePlainJson(gzipIn)
                }
                gcmIn.verifyTag()
                return result
            }
        } catch (e: BackupAuthException) {
            throw e
        } catch (e: BackupException) {
            throw e
        } catch (e: AEADBadTagException) {
            throw BackupAuthException("Wrong password or corrupted backup", e)
        } catch (e: Exception) {
            if (hasCause<AEADBadTagException>(e)) {
                throw BackupAuthException("Wrong password or corrupted backup", e)
            }
            throw BackupException("Could not read backup: ${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            keyBytes?.let { Arrays.fill(it, 0) }
        }
    }

    /** RFC 2898 PBKDF2-HMAC-SHA256 using `javax.crypto.Mac` (portable across API 24-36). */
    internal fun pbkdf2HmacSha256(
        password: CharArray,
        salt: ByteArray,
        iterations: Int,
        dkLen: Int
    ): ByteArray {
        val pwBytes = String(password).toByteArray(Charsets.UTF_8)
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(pwBytes, "HmacSHA256"))
            val hLen = mac.macLength
            val blocks = (dkLen + hLen - 1) / hLen
            val out = ByteArray(dkLen)
            val blockIdx = ByteArray(4)
            var offset = 0

            for (i in 1..blocks) {
                blockIdx[0] = (i ushr 24).toByte()
                blockIdx[1] = (i ushr 16).toByte()
                blockIdx[2] = (i ushr 8).toByte()
                blockIdx[3] = i.toByte()

                mac.reset()
                mac.update(salt)
                mac.update(blockIdx)
                var u = mac.doFinal()
                val t = u.copyOf()

                for (j in 2..iterations) {
                    mac.reset()
                    u = mac.doFinal(u)
                    for (k in t.indices) {
                        t[k] = (t[k].toInt() xor u[k].toInt()).toByte()
                    }
                }
                val copyLen = minOf(hLen, dkLen - offset)
                System.arraycopy(t, 0, out, offset, copyLen)
                offset += copyLen
                Arrays.fill(u, 0)
                Arrays.fill(t, 0)
            }
            return out
        } finally {
            Arrays.fill(pwBytes, 0)
        }
    }

    private data class EnvelopeHeader(
        val format: String,
        val version: Int,
        val kdf: String,
        val iterations: Int,
        val saltB64: String,
        val ivB64: String,
        val payloadType: String
    )

    private fun canonicalAad(
        format: String,
        version: Int,
        kdf: String,
        iterations: Int,
        saltB64: String,
        ivB64: String,
        payloadType: String
    ): ByteArray = "$format|$version|$kdf|$iterations|$saltB64|$ivB64|$payloadType".toByteArray(Charsets.UTF_8)

    private fun readHeaderBeforeCt(input: InputStream): String {
        val marker = "\"ct\":\"".toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        var matched = 0
        var total = 0
        while (total < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) throw BackupException("Invalid backup envelope")
            out.write(b)
            total++
            if (b.toByte() == marker[matched]) {
                matched++
                if (matched == marker.size) {
                    val raw = out.toString("UTF-8")
                    return raw.removeSuffix("\"ct\":\"").trimEnd().removeSuffix(",") + "}"
                }
            } else {
                matched = if (b.toByte() == marker[0]) 1 else 0
            }
        }
        throw BackupException("Backup header is too large or invalid")
    }

    private fun parseAndValidateHeader(headerJson: String): EnvelopeHeader {
        val obj = try {
            JSONObject(headerJson)
        } catch (e: Exception) {
            throw BackupException("Invalid backup header JSON", e)
        }
        val format = obj.optString("format", "")
        val version = obj.optInt("v", -1)
        val kdf = obj.optString("kdf", "")
        val iter = obj.optInt("iter", -1)
        val saltB64 = obj.optString("salt", "")
        val ivB64 = obj.optString("iv", "")
        val payloadType = obj.optString("payload", "")

        if (format != FORMAT || version != VERSION || kdf != KDF || payloadType != PAYLOAD_TYPE) {
            throw BackupException("Unsupported backup format or version")
        }
        if (iter !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw BackupException("Unsupported key derivation parameters")
        }
        if (saltB64.isEmpty() || ivB64.isEmpty()) {
            throw BackupException("Incomplete backup encryption header")
        }
        return EnvelopeHeader(format, version, kdf, iter, saltB64, ivB64, payloadType)
    }

    private fun decodeStrictB64(b64: String, expectedBytes: Int): ByteArray {
        val bytes = try {
            Base64.decode(b64, Base64.NO_WRAP)
        } catch (e: Exception) {
            throw BackupException("Invalid backup header encoding", e)
        }
        if (bytes.size != expectedBytes) throw BackupException("Invalid backup header length")
        return bytes
    }

    private inline fun <reified E : Throwable> hasCause(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is E) return true
            cur = cur.cause
        }
        return false
    }

    private class AesGcmOutputStream(
        private val target: OutputStream,
        private val cipher: Cipher
    ) : OutputStream() {
        private val single = ByteArray(1)
        private var finished = false

        override fun write(b: Int) {
            single[0] = b.toByte()
            write(single, 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            val enc = cipher.update(b, off, len)
            if (enc != null && enc.isNotEmpty()) target.write(enc)
        }

        fun finish() {
            if (finished) return
            finished = true
            val tail = cipher.doFinal()
            if (tail != null && tail.isNotEmpty()) target.write(tail)
            target.flush()
        }
    }

    private class QuoteTerminatedInputStream(private val source: InputStream) : InputStream() {
        private var eof = false

        override fun read(): Int {
            if (eof) return -1
            val b = source.read()
            if (b == -1 || b == '"'.code) {
                eof = true
                return -1
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (eof || len <= 0) return -1
            var count = 0
            while (count < len) {
                val v = read()
                if (v == -1) break
                b[off + count] = v.toByte()
                count++
            }
            return if (count == 0) -1 else count
        }
    }

    private class AesGcmDecryptInputStream(
        private val source: InputStream,
        private val cipher: Cipher
    ) : InputStream() {
        private val encBuf = ByteArray(IO_CHUNK_BYTES)
        private var plainBuf: ByteArray = ByteArray(0)
        private var plainPos = 0
        private var tagVerified = false

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else (one[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len <= 0) return 0
            while (plainPos >= plainBuf.size) {
                if (tagVerified) return -1
                if (!refill()) return -1
            }
            val copy = minOf(len, plainBuf.size - plainPos)
            System.arraycopy(plainBuf, plainPos, b, off, copy)
            plainPos += copy
            return copy
        }

        fun verifyTag() {
            while (!tagVerified) {
                refill()
            }
        }

        private fun refill(): Boolean {
            val n = source.read(encBuf)
            if (n < 0) {
                val tail = try {
                    cipher.doFinal()
                } catch (e: AEADBadTagException) {
                    throw BackupAuthException("Wrong password or corrupted backup", e)
                } catch (e: Exception) {
                    throw IOException("Decryption finalize failed", e)
                }
                tagVerified = true
                plainBuf = tail ?: ByteArray(0)
                plainPos = 0
                return plainBuf.isNotEmpty()
            }
            if (n == 0) return false
            val dec = cipher.update(encBuf, 0, n)
            plainBuf = dec ?: ByteArray(0)
            plainPos = 0
            return true
        }
    }
}
