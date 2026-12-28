package com.anonymousx97.ophis.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionManagerTest {

    private fun sampleFingerprint(pkg: String = "com.example.chat", key: String = "Alice"): ChatFingerprint =
        ChatFingerprint(
            packageName = pkg,
            key = key,
            kind = "dm",
            subtitle = "online",
            subtitleIsList = false,
            hasStructure = true,
            lastItemsHash = "abc123def456",
            tailItemHashes = listOf("11111111", "22222222")
        )

    @Test
    fun createsConcurrentSessionsWithUniqueNotificationIdsAndTracksLifecycle() {
        var now = 1_000L
        var seq = 1
        val manager = SessionManager(clockMs = { now }, idGenerator = { "s-${seq++}" })

        val s1 = manager.createSession(
            moduleId = "mod-a",
            commandName = "slow",
            trigger = ".slow",
            originPackage = "com.example.chat",
            originWindowId = 7,
            originSourceId = "com.example.chat:1",
            fingerprint = sampleFingerprint(key = "Alice"),
            replyKey = "{\"snippet\":\"hi\"}",
            replyMetaJson = "{\"sender\":\"Alice\",\"snippet\":\"hi\",\"time\":\"10:00 AM\"}",
            parentSessionId = "parent-1"
        )
        now = 2_000L
        val s2 = manager.createSession(
            moduleId = "mod-b",
            commandName = "other",
            trigger = ".other",
            originPackage = "com.example.chat",
            originWindowId = 8,
            originSourceId = "com.example.chat:2",
            fingerprint = sampleFingerprint(key = "Bob")
        )

        assertEquals(2, manager.count())
        assertNotEquals(s1.id, s2.id)
        assertNotEquals(s1.notificationId, s2.notificationId)
        assertEquals(1_000L, s1.createdAtMs)
        assertTrue(s1.hasReplyContext)
        assertFalse(s2.hasReplyContext)
        assertEquals(SessionStatus.RUNNING, manager.get(s1.id)?.status)
        assertNull(manager.getReadyResult(s1.id))

        now = 5_000L
        val ready = manager.markReady(s1.id, "done!")
        assertNotNull(ready)
        assertEquals(SessionStatus.READY, ready!!.status)
        assertEquals(5_000L, ready.completedAtMs)
        assertEquals("done!", manager.getReadyResult(s1.id)?.second)
        assertEquals("parent-1", s1.parentSessionId)
        now = 6_000L
        val edited = manager.updateReadyResult(s1.id, "updated!")
        assertNotNull(edited)
        assertEquals(s1.notificationId, edited!!.session.notificationId)
        assertEquals("updated!", manager.getReadyResult(s1.id)?.second)
        assertEquals(6_000L, edited.completedAtMs)
        assertNull(manager.updateReadyResult(s2.id, "cannot edit running"))
        assertEquals(SessionStatus.RUNNING, manager.get(s2.id)?.status)

        val discarded = manager.discard(s1.id)
        assertNotNull(discarded)
        assertNull(manager.get(s1.id))
        assertNull(manager.getReadyResult(s1.id))
        assertEquals(1, manager.count())

        val cleared = manager.clearAll()
        assertEquals(1, cleared.size)
        assertEquals(s2.id, cleared[0].session.id)
        assertEquals(0, manager.count())
    }

    @Test
    fun insertHandlerAttachRequestAndDetachWorkSafely() {
        val manager = SessionManager()
        val seen = ArrayList<String>()
        val handler: (String) -> Boolean = { id ->
            seen.add(id)
            id == "ok"
        }

        assertFalse(manager.requestInsert("ok"))
        manager.attachInsertHandler(handler)
        assertTrue(manager.requestInsert("ok"))
        assertFalse(manager.requestInsert("missing"))
        assertEquals(listOf("ok", "missing"), seen)

        val other: (String) -> Boolean = { false }
        manager.detachInsertHandler(other)
        assertTrue(manager.requestInsert("ok"))

        manager.detachInsertHandler(handler)
        assertFalse(manager.requestInsert("ok"))
    }

    @Test
    fun foregroundPlannerMergesPlainFifoAndPopsOldestWhenAnyHasReply() {
        var now = 1_000L
        var seq = 1
        val manager = SessionManager(clockMs = { now }, idGenerator = { "f-${seq++}" })
        val fp = sampleFingerprint(key = "Alice")

        val plain1 = manager.createSession(
            "m1", "a", ".a", "com.example.chat", 1, "s1", fp
        )
        now = 2_000L
        val plain2 = manager.createSession(
            "m1", "b", ".b", "com.example.chat", 1, "s1", fp
        )
        manager.markReady(plain2.id, "second")
        now = 3_000L
        manager.markReady(plain1.id, "first")

        val mergedRes = SessionForegroundPlanner.plan(manager.listRecords(), fp)
        assertTrue(mergedRes.plan is ForegroundPlan.Merge)
        val merged = mergedRes.plan as ForegroundPlan.Merge
        assertEquals("first\n\n---\n\nsecond", merged.joinedText)
        assertEquals(listOf(plain1.id, plain2.id), merged.records.map { it.session.id })

        // Adding a reply-scoped session switches to PopOldest (FIFO).
        now = 4_000L
        val withReply = manager.createSession(
            "m1", "c", ".c", "com.example.chat", 1, "s1", fp,
            replyKey = "r1",
            replyMetaJson = "{\"snippet\":\"yo\"}"
        )
        manager.markReady(withReply.id, "third")
        val popRes = SessionForegroundPlanner.plan(manager.listRecords(), fp)
        assertTrue(popRes.plan is ForegroundPlan.PopOldest)
        val pop = popRes.plan as ForegroundPlan.PopOldest
        assertEquals(plain1.id, pop.record.session.id)
        assertEquals(3, pop.totalCount)
    }

    @Test
    fun foregroundPlannerSkipsAmbiguousRunningAndDisallowed() {
        var now = 1_000L
        var seq = 1
        val manager = SessionManager(clockMs = { now }, idGenerator = { "a-${seq++}" })
        val originFp = ChatFingerprint.generic("com.example.chat")
        val sAmbig = manager.createSession("m1", "a", ".a", "com.example.chat", 1, "", originFp)
        manager.markReady(sAmbig.id, "ambig")

        // Running session in same generic field.
        manager.createSession("m1", "run", ".r", "com.example.chat", 1, "s1", originFp)
        assertEquals("Jobs: 1 running, 1 ready", manager.formatJobsSummary())

        val ambigRes = SessionForegroundPlanner.plan(manager.listRecords(), originFp, currentWindowId = 1, currentSourceId = "s1")
        assertTrue(ambigRes.plan is ForegroundPlan.None)
        assertEquals(1, ambigRes.skippedAmbiguous)
        assertEquals(1, ambigRes.runningMatching)

        // Disallowed module skipped even on STRONG match.
        val structFp = sampleFingerprint(key = "Alice")
        val sStruct = manager.createSession("m1", "s", ".s", "com.example.chat", 1, "s1", structFp)
        manager.markReady(sStruct.id, "ok")
        val blockedRes = SessionForegroundPlanner.plan(
            records = manager.listRecords(),
            currentFingerprint = structFp,
            isModuleAllowed = { modId, _ -> modId != "m1" }
        )
        assertTrue(blockedRes.plan is ForegroundPlan.None)
        assertEquals(1, blockedRes.skippedDisallowed)
    }

    @Test
    fun sessionQuotaAndExpiryEvictionsWork() {
        var now = 1_000L
        var seq = 1
        val manager = SessionManager(clockMs = { now }, idGenerator = { "q-${seq++}" })
        val fp = sampleFingerprint(key = "Alice")

        val s1 = manager.createSession("m1", "a", ".a", "com.example.chat", 1, "s1", fp)
        val s2 = manager.createSession("m1", "b", ".b", "com.example.chat", 1, "s1", fp)
        val s3 = manager.createSession("m2", "c", ".c", "com.example.chat", 1, "s1", fp)

        manager.markReady(s1.id, "x", expiresAtMs = 1_500L, payloadBytes = 100L)
        now = 1_100L
        manager.markReady(s2.id, "y", expiresAtMs = null, payloadBytes = 400L)
        now = 1_200L
        manager.markReady(s3.id, "z", expiresAtMs = null, payloadBytes = 400L)

        assertEquals(500L, manager.nextExpiryDelayMs()?.plus(200L))
        now = 1_600L
        val expired = manager.sweepExpired()
        assertEquals(listOf(s1.id), expired.map { it.session.id })

        val modEvicted = manager.evictOverModuleQuota("m1", maxModuleBytes = 300L)
        assertEquals(listOf(s2.id), modEvicted.map { it.session.id })

        val s4 = manager.createSession("m2", "d", ".d", "com.example.chat", 1, "s1", fp)
        now = 1_700L
        manager.markReady(s4.id, "w", expiresAtMs = null, payloadBytes = 200L)
        val smallEvicted = manager.evictSmallOverCap(maxSmallCount = 1, isLarge = { false })
        assertEquals(listOf(s3.id), smallEvicted.map { it.session.id })
        assertEquals(1, manager.count())

        val globalEvicted = manager.evictOverGlobalQuota(maxGlobalBytes = 100L)
        assertEquals(listOf(s4.id), globalEvicted.map { it.session.id })
        assertEquals(0, manager.count())
    }

    @Test
    fun triggerSpanMatcherAndInputSafetyHandleAllModes() {
        // start (no suffix)
        val s1 = TriggerSpanMatcher.match(".ping", ".ping", TriggerMatchMode.START, null)
        assertNotNull(s1)
        assertEquals("", s1!!.argsText)
        assertEquals("", s1.after)
        assertNull(TriggerSpanMatcher.match("hi check.ping", ".ping", TriggerMatchMode.START, null))

        val sLead = TriggerSpanMatcher.match(".ping see you later", ".ping", TriggerMatchMode.START, null)
        assertNotNull(sLead)
        assertEquals("see you later" to 0, TriggerSpanMatcher.stripSpan(sLead!!.before, sLead.after))
        assertEquals("pong! see you later", InputSafetyHelper.insertAtSpan(sLead.before, sLead.after, "pong!"))

        // start with closing suffix "$"
        assertNull(TriggerSpanMatcher.match(".tr hello", ".tr", TriggerMatchMode.START, "$"))
        assertNull(TriggerSpanMatcher.match(".trans hello$", ".tr", TriggerMatchMode.START, "$"))
        val sSuf = TriggerSpanMatcher.match(".tr hello world$ call me", ".tr", TriggerMatchMode.START, "$")
        assertNotNull(sSuf)
        assertEquals("hello world", sSuf!!.argsText)
        assertEquals("call me" to 0, TriggerSpanMatcher.stripSpan(sSuf.before, sSuf.after))
        assertEquals("hola call me", InputSafetyHelper.insertAtSpan(sSuf.before, sSuf.after, "hola"))

        // exact
        assertNotNull(TriggerSpanMatcher.match(".tldr", ".tldr", TriggerMatchMode.EXACT, null))
        assertNull(TriggerSpanMatcher.match("hi .tldr", ".tldr", TriggerMatchMode.EXACT, null))

        // end (legacy)
        val sEnd = TriggerSpanMatcher.match("see you .sig", ".sig", TriggerMatchMode.END, null)
        assertNotNull(sEnd)
        assertEquals("see you ", sEnd!!.before)
        assertEquals("see you — Alice", InputSafetyHelper.insertAtSpan(sEnd.before, sEnd.after, "— Alice"))

        // any with suffix (middle of draft)
        val sAny = TriggerSpanMatcher.match("Hey Alex, .tr good morning$ hope well", ".tr", TriggerMatchMode.ANY, "$")
        assertNotNull(sAny)
        assertEquals("good morning", sAny!!.argsText)
        assertEquals("Hey Alex, hope well" to 10, TriggerSpanMatcher.stripSpan(sAny.before, sAny.after))
        assertEquals("Hey Alex, buenos días hope well", InputSafetyHelper.insertAtSpan(sAny.before, sAny.after, "buenos días"))

        // InputSafetyHelper
        assertTrue(InputSafetyHelper.canAutoWriteInput("", "old", showingHint = false))
        assertTrue(InputSafetyHelper.canAutoWriteInput("hint", "old", showingHint = true))
        assertTrue(InputSafetyHelper.canAutoWriteInput("old", "old", showingHint = false))
        assertFalse(InputSafetyHelper.canAutoWriteInput("old wait", "old", showingHint = false))
        assertEquals("", InputSafetyHelper.resolveEffectiveInputText("Message", showingHint = true, nodeHint = null))
        assertEquals("", InputSafetyHelper.resolveEffectiveInputText("Message", showingHint = false, nodeHint = "Message"))
        assertEquals("", InputSafetyHelper.resolveEffectiveInputText("Message\u00A0", showingHint = false, nodeHint = "Message"))
        assertEquals("", InputSafetyHelper.resolveEffectiveInputText("Message", showingHint = false, nodeHint = null, knownHint = "Message"))
        assertEquals("Message draft", InputSafetyHelper.resolveEffectiveInputText("Message draft", showingHint = false, nodeHint = null, knownHint = "Message"))
        assertEquals("   ", InputSafetyHelper.resolveEffectiveInputText("   ", showingHint = false, nodeHint = "   "))
    }

    @Test
    fun liveStateTracksActivePackageChanges() {
        val manager = SessionManager()
        val fp = sampleFingerprint(pkg = "com.whatsapp", key = "Alice")
        val s = manager.createSession("m1", "slow", ".slow", "com.whatsapp", 1, "s1", fp)
        val live = SessionLiveState(
            sessionId = s.id,
            originPackage = "com.whatsapp",
            fingerprint = fp,
            originBefore = "",
            originAfter = "",
            expectedInputText = "",
            autoCleared = true
        )
        manager.registerLiveState(live)
        assertFalse(live.contextChanged.get())

        manager.onActivePackageChanged("com.android.chrome")
        assertTrue(live.contextChanged.get())
        manager.removeLiveState(s.id)
        assertNull(manager.getLiveState(s.id))
    }
}
