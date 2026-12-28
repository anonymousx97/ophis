package com.anonymousx97.ophis.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class BoundedReadTest {

    @Test
    fun readBoundedUtf8_readsContentWithinLimitAndStripsBom() {
        val bytes = "\uFEFF{\"hello\":\"world\"}".toByteArray(Charsets.UTF_8)
        val result = readBoundedUtf8(ByteArrayInputStream(bytes), maxBytes = 64)
        assertEquals("{\"hello\":\"world\"}", result)
    }

    @Test
    fun readBoundedUtf8_allowsContentExactlyAtLimit() {
        val bytes = "a".repeat(32).toByteArray(Charsets.UTF_8)
        val result = readBoundedUtf8(ByteArrayInputStream(bytes), maxBytes = 32)
        assertEquals("a".repeat(32), result)
    }

    @Test
    fun readBoundedUtf8_returnsNullAndStopsReadingWhenOverLimit() {
        var bytesRead = 0
        val infiniteStream = object : InputStream() {
            override fun read(): Int {
                bytesRead++
                return 'x'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = minOf(len, 1024)
                for (i in 0 until n) b[off + i] = 'x'.code.toByte()
                bytesRead += n
                return n
            }
        }
        val result = readBoundedUtf8(infiniteStream, maxBytes = 100)
        assertNull(result)
        assertTrue("Expected bounded read, got $bytesRead bytes", bytesRead <= 101)
    }
}
