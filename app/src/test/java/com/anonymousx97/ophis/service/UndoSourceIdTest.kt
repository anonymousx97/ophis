package com.anonymousx97.ophis.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class UndoSourceIdTest {

    @Test
    fun formatUndoSourceId_distinguishesSameHashAcrossPackages() {
        val first = formatUndoSourceId("com.app.one", 12345)
        val second = formatUndoSourceId("com.app.two", 12345)
        assertNotEquals(first, second)
        assertEquals("com.app.one:12345", first)
        assertEquals(":12345", formatUndoSourceId(null, 12345))
    }
}
