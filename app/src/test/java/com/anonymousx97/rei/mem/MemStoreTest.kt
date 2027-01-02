package com.anonymousx97.rei.mem

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemStoreTest {

    @Test
    fun keepsEntriesOnReadAndExpiresByTtl() {
        var now = 1_000L
        var seq = 1
        val store = MemStore(clockMs = { now }, idGenerator = { "mem-${seq++}" })

        val data = byteArrayOf(1, 2, 3, 4)
        val id = store.put(data, "image/jpeg", "../photo.jpg", ttlMs = 30_000L)
        assertNotNull(id)
        // Multiple reads succeed before expiry.
        assertArrayEquals(data, store.get(id!!)?.bytes)
        assertArrayEquals(data, store.get(id)?.bytes)
        assertEquals("photo.jpg", store.getMeta(id)?.displayName)
        assertEquals(4L, store.totalBytes())

        now = 31_000L
        assertNull(store.get(id))
        assertEquals(0L, store.totalBytes())
    }

    @Test
    fun enforcesModuleAndGlobalQuotasAndRejectsOversized() {
        var now = 0L
        var seq = 1
        val store = MemStore(clockMs = { now }, idGenerator = { "m-${seq++}" })

        val id1 = store.put(ByteArray(60), "audio/ogg", "a.ogg", moduleId = "mod1", maxModuleBytes = 100L, maxGlobalBytes = 120L)
        val id2 = store.put(ByteArray(60), "audio/ogg", "b.ogg", moduleId = "mod1", maxModuleBytes = 100L, maxGlobalBytes = 120L)
        assertNotNull(id1)
        assertNotNull(id2)
        // id1 evicted due to module quota (60 + 60 > 100).
        assertNull(store.get(id1!!))
        assertNotNull(store.get(id2!!))

        // Reject single item bigger than cap.
        assertNull(store.put(ByteArray(150), "image/png", "big.png", maxGlobalBytes = 120L))

        assertTrue(isSupportedMediaMime("audio/ogg"))
        assertTrue(isSupportedMediaMime("image/jpeg"))
        assertFalse(isSupportedMediaMime("application/pdf"))

        val bounded = readStreamBoundedBytes(ByteArray(10).inputStream(), 10)
        assertNotNull(bounded)
        assertNull(readStreamBoundedBytes(ByteArray(11).inputStream(), 10))
    }

    @Test
    fun breakdownByModule_groupsUnscopedAndSortsDescending() {
        var now = 0L
        var seq = 1
        val store = MemStore(clockMs = { now }, idGenerator = { "b-${seq++}" })

        store.put(ByteArray(20), "image/png", "a.png", moduleId = "alpha")
        store.put(ByteArray(50), "image/png", "b.png", moduleId = "beta")
        store.put(ByteArray(40), "image/png", "c.png", moduleId = "alpha")
        store.put(ByteArray(10), "image/png", "u.png", moduleId = null)

        val breakdown = store.breakdownByModule()
        assertEquals(listOf("alpha" to 60L, "beta" to 50L, "unscoped" to 10L), breakdown.entries.map { it.key to it.value })
    }
}
