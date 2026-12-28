package com.anonymousx97.ophis.manager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LogBufferTest {

    @Before
    fun setUp() {
        LogBuffer.clear()
    }

    @Test
    fun capsBufferAtMaxLinesDroppingOldest() {
        for (i in 1..(LogBuffer.MAX_LINES + 25)) {
            LogBuffer.log("Test", "line-$i")
        }
        assertEquals(LogBuffer.MAX_LINES, LogBuffer.size())
        val dumped = LogBuffer.dump()
        assertFalse(dumped.contains("line-1\n"))
        assertTrue(dumped.contains("line-26"))
        assertTrue(dumped.contains("line-${LogBuffer.MAX_LINES + 25}"))
    }

    @Test
    fun logErrorCapturesClassMessageAndStack() {
        val cause = IllegalStateException("root cause")
        val error = RuntimeException("outer failure", cause)
        LogBuffer.logError("Lua", "init failed", error)

        val dumped = LogBuffer.dump()
        assertTrue(dumped.contains("ERROR init failed: java.lang.RuntimeException: outer failure"))
        assertTrue(dumped.contains("at "))
        assertTrue(dumped.contains("Caused by: java.lang.IllegalStateException: root cause"))
    }

    @Test
    fun clearEmptiesBuffer() {
        LogBuffer.log("Test", "hello")
        assertEquals(1, LogBuffer.size())
        LogBuffer.clear()
        assertEquals(0, LogBuffer.size())
        assertEquals("", LogBuffer.dump())
    }
}
