package com.anonymousx97.ophis.backup

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.Writer
import java.security.MessageDigest

/** Shared chunked I/O, temp-dir hygiene, and single-pass Base64/SHA-256 helpers. */
internal object BackupIo {
    const val TEMP_DIR_NAME = "backup_tmp"
    const val RAW_B64_CHUNK_BYTES = 48 * 1024 // divisible by 3 -> zero mid-stream '=' padding
    const val STREAM_COPY_BYTES = 64 * 1024

    fun tempDir(noBackupFilesDir: File): File = File(noBackupFilesDir, TEMP_DIR_NAME)

    fun cleanupTempDir(noBackupFilesDir: File) {
        try {
            val dir = tempDir(noBackupFilesDir)
            if (dir.exists()) dir.deleteRecursively()
        } catch (_: Exception) {
        }
    }

    fun copyChunked(input: InputStream, output: OutputStream): Long {
        val buf = ByteArray(STREAM_COPY_BYTES)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            output.write(buf, 0, n)
            total += n
        }
        output.flush()
        return total
    }

    fun writeJsonString(writer: Writer, value: String) {
        writer.write('"'.code)
        for (ch in value) {
            when (ch) {
                '"' -> writer.write("\\\"")
                '\\' -> writer.write("\\\\")
                '\b' -> writer.write("\\b")
                '\u000C' -> writer.write("\\f")
                '\n' -> writer.write("\\n")
                '\r' -> writer.write("\\r")
                '\t' -> writer.write("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        writer.write(String.format("\\u%04x", ch.code))
                    } else {
                        writer.write(ch.code)
                    }
                }
            }
        }
        writer.write('"'.code)
    }

    /**
     * Reads [input] once in 48 KB chunks, writing continuous `NO_WRAP` base64 to [writer]
     * and returning `(sha256Hex, totalRawBytes)`.
     */
    fun streamBase64AndHash(input: InputStream, writer: Writer): Pair<String, Long> {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(RAW_B64_CHUNK_BYTES)
        var carry = ByteArray(0)
        var total = 0L

        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            md.update(buf, 0, n)
            total += n
            val combined = if (carry.isEmpty()) {
                if (n == buf.size) buf else buf.copyOf(n)
            } else {
                ByteArray(carry.size + n).also {
                    System.arraycopy(carry, 0, it, 0, carry.size)
                    System.arraycopy(buf, 0, it, carry.size, n)
                }
            }
            val fullLen = (combined.size / 3) * 3
            if (fullLen > 0) {
                writer.write(Base64.encodeToString(combined, 0, fullLen, Base64.NO_WRAP))
            }
            carry = if (fullLen < combined.size) combined.copyOfRange(fullLen, combined.size) else ByteArray(0)
        }
        if (carry.isNotEmpty()) {
            writer.write(Base64.encodeToString(carry, Base64.NO_WRAP))
        }
        val hex = md.digest().joinToString("") { "%02x".format(it) }
        return hex to total
    }

    fun isSafeRelativeBackupPath(relPath: String): Boolean {
        if (relPath.isEmpty() || relPath.startsWith("/") || relPath.contains('\\')) return false
        if (relPath.contains('\u0000')) return false
        val parts = relPath.split('/')
        if (parts.size < 2) return false
        return parts.all { it.isNotEmpty() && it != "." && it != ".." }
    }

    fun sha256File(file: File): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(STREAM_COPY_BYTES)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        null
    }
}

/**
 * Minimal streaming JSON reader supporting chunked base64 string decoding so even large
 * files inside `packages/` never allocate a full-file `String` in RAM.
 */
internal class StreamingJsonReader(private val reader: BufferedReader) {
    private var peeked: Int = -2

    private fun nextChar(): Int {
        if (peeked != -2) {
            val c = peeked
            peeked = -2
            return c
        }
        return reader.read()
    }

    private fun peekChar(): Int {
        if (peeked == -2) peeked = reader.read()
        return peeked
    }

    private fun skipWs() {
        while (true) {
            val c = peekChar()
            if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) {
                nextChar()
            } else {
                break
            }
        }
    }

    fun expectChar(expected: Char) {
        skipWs()
        val c = nextChar()
        if (c != expected.code) throw BackupException("Malformed backup JSON (expected '$expected')")
    }

    fun tryConsume(expected: Char): Boolean {
        skipWs()
        if (peekChar() == expected.code) {
            nextChar()
            return true
        }
        return false
    }

    fun readString(): String {
        skipWs()
        val quote = nextChar()
        if (quote != '"'.code) throw BackupException("Malformed backup JSON string")
        val sb = StringBuilder()
        while (true) {
            val c = nextChar()
            if (c < 0) throw BackupException("Unterminated JSON string")
            if (c == '"'.code) return sb.toString()
            if (c == '\\'.code) {
                sb.append(readEscape())
            } else {
                sb.append(c.toChar())
            }
        }
    }

    /**
     * Streams a base64 JSON string value directly into [onDecodedBytes] in bounded chunks,
     * returning `(sha256Hex, totalDecodedBytes)`.
     */
    fun streamBase64String(onDecodedBytes: (ByteArray, Int) -> Unit): Pair<String, Long> {
        skipWs()
        val quote = nextChar()
        if (quote != '"'.code) throw BackupException("Malformed backup base64 field")
        val md = MessageDigest.getInstance("SHA-256")
        val quad = CharArray(4096) // multiple of 4
        var quadLen = 0
        var total = 0L

        fun flushQuad() {
            if (quadLen == 0) return
            val decoded = try {
                Base64.decode(String(quad, 0, quadLen), Base64.NO_WRAP)
            } catch (e: Exception) {
                throw BackupException("Invalid base64 file data", e)
            }
            if (decoded.isNotEmpty()) {
                md.update(decoded, 0, decoded.size)
                onDecodedBytes(decoded, decoded.size)
                total += decoded.size
            }
            quadLen = 0
        }

        while (true) {
            val c = nextChar()
            if (c < 0) throw BackupException("Unterminated base64 JSON string")
            if (c == '"'.code) break
            val ch = if (c == '\\'.code) readEscape() else c.toChar()
            if (ch == '\n' || ch == '\r' || ch == ' ' || ch == '\t') continue
            quad[quadLen++] = ch
            if (quadLen == quad.size) flushQuad()
        }
        flushQuad()
        val hex = md.digest().joinToString("") { "%02x".format(it) }
        return hex to total
    }

    fun readInt(): Int = readNumberToken().toIntOrNull()
        ?: throw BackupException("Malformed integer in backup JSON")

    fun readLong(): Long = readNumberToken().toLongOrNull()
        ?: throw BackupException("Malformed long in backup JSON")

    fun readNullableString(): String? {
        skipWs()
        return if (peekChar() == 'n'.code) {
            readLiteral("null")
            null
        } else {
            readString()
        }
    }

    fun readStringList(): List<String> {
        val out = ArrayList<String>()
        readArray { out.add(readString()) }
        return out
    }

    fun readObject(onField: (String) -> Unit) {
        expectChar('{')
        if (tryConsume('}')) return
        while (true) {
            val key = readString()
            expectChar(':')
            onField(key)
            if (tryConsume(',')) continue
            expectChar('}')
            return
        }
    }

    fun readArray(onItem: () -> Unit) {
        expectChar('[')
        if (tryConsume(']')) return
        while (true) {
            onItem()
            if (tryConsume(',')) continue
            expectChar(']')
            return
        }
    }

    fun readJsonObject(): JSONObject {
        val obj = JSONObject()
        readObject { key -> obj.put(key, readValue()) }
        return obj
    }

    fun readJsonArray(): JSONArray {
        val arr = JSONArray()
        readArray { arr.put(readValue()) }
        return arr
    }

    fun skipValue() {
        skipWs()
        when (peekChar()) {
            '"'.code -> skipString()
            '{'.code -> readObject { skipValue() }
            '['.code -> readArray { skipValue() }
            't'.code -> readLiteral("true")
            'f'.code -> readLiteral("false")
            'n'.code -> readLiteral("null")
            else -> readNumberToken()
        }
    }

    private fun readValue(): Any {
        skipWs()
        return when (peekChar()) {
            '"'.code -> readString()
            '{'.code -> readJsonObject()
            '['.code -> readJsonArray()
            't'.code -> { readLiteral("true"); true }
            'f'.code -> { readLiteral("false"); false }
            'n'.code -> { readLiteral("null"); JSONObject.NULL }
            else -> {
                val raw = readNumberToken()
                raw.toLongOrNull() ?: raw.toDoubleOrNull()
                    ?: throw BackupException("Malformed number in backup JSON")
            }
        }
    }

    private fun skipString() {
        expectChar('"')
        while (true) {
            val c = nextChar()
            if (c < 0) throw BackupException("Unterminated JSON string")
            if (c == '"'.code) return
            if (c == '\\'.code) readEscape()
        }
    }

    private fun readNumberToken(): String {
        skipWs()
        val sb = StringBuilder()
        while (true) {
            val c = peekChar()
            if (c in '0'.code..'9'.code || c == '-'.code || c == '+'.code || c == '.'.code || c == 'e'.code || c == 'E'.code) {
                sb.append(nextChar().toChar())
            } else {
                break
            }
        }
        if (sb.isEmpty()) throw BackupException("Malformed backup JSON value")
        return sb.toString()
    }

    private fun readLiteral(lit: String) {
        for (ch in lit) {
            if (nextChar() != ch.code) throw BackupException("Malformed backup JSON literal")
        }
    }

    private fun readEscape(): Char = when (val esc = nextChar()) {
        '"'.code -> '"'
        '\\'.code -> '\\'
        '/'.code -> '/'
        'b'.code -> '\b'
        'f'.code -> '\u000C'
        'n'.code -> '\n'
        'r'.code -> '\r'
        't'.code -> '\t'
        'u'.code -> {
            val hex = CharArray(4) { i ->
                val c = nextChar()
                if (c < 0) throw BackupException("Invalid unicode escape")
                c.toChar()
            }
            String(hex).toIntOrNull(16)?.toChar() ?: throw BackupException("Invalid unicode escape")
        }
        else -> throw BackupException("Invalid JSON escape sequence")
    }
}
