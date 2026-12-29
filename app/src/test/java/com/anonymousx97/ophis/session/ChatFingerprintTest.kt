package com.anonymousx97.ophis.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFingerprintTest {

    @Test
    fun structuredMatchUsesPackageAndTitleOnlyAndPreservesRealDrafts() {
        val origin = ChatFingerprint(
            packageName = "com.whatsapp",
            key = "Family",
            kind = "group",
            subtitle = "Alice, Bob, You",
            subtitleIsList = true,
            hasStructure = true,
            lastItemsHash = "aaa",
            tailItemHashes = listOf("1", "2"),
            hasPfp = true
        )
        val sameTitleChangedMeta = origin.copy(
            kind = "dm",
            subtitle = "typing…",
            subtitleIsList = false,
            lastItemsHash = "zzz",
            tailItemHashes = listOf("8", "9"),
            hasPfp = false
        )
        val okRes = ChatFingerprintMatcher.compareDetailed(origin, sameTitleChangedMeta)
        assertEquals(ContextMatch.STRONG, okRes.match)
        assertEquals("ok", okRes.reason)
        assertTrue(ChatFingerprintMatcher.hasSameIdentity(origin, sameTitleChangedMeta))

        val diffTitle = origin.copy(key = "Work")
        assertEquals(ContextMatch.MISMATCH, ChatFingerprintMatcher.compareDetailed(origin, diffTitle).match)
        assertEquals("key", ChatFingerprintMatcher.compareDetailed(origin, diffTitle).reason)
        assertFalse(ChatFingerprintMatcher.hasSameIdentity(origin, diffTitle))

        val diffPkg = origin.copy(packageName = "org.telegram.messenger")
        assertEquals(ContextMatch.MISMATCH, ChatFingerprintMatcher.compareDetailed(origin, diffPkg).match)
        assertEquals("pkg", ChatFingerprintMatcher.compareDetailed(origin, diffPkg).reason)

        assertEquals("done", SessionTextHelper.resolveDeferredInsertText("", ".slow", "done"))
        assertEquals("done", SessionTextHelper.resolveDeferredInsertText(".slow", ".slow", "done"))
        assertEquals("draft\ndone", SessionTextHelper.resolveDeferredInsertText("draft", ".slow", "done"))
        assertEquals("draft \ndone", SessionTextHelper.resolveDeferredInsertText("draft .slow", ".slow", "done"))
        assertEquals("line1\ndone", SessionTextHelper.resolveDeferredInsertText("line1\n", ".slow", "done"))
    }
}
