package com.anonymousx97.ophis.session

import com.anonymousx97.ophis.manager.RamPolicy
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal enum class TriggerMatchMode {
    START,
    EXACT,
    END,
    ANY;

    companion object {
        fun fromRaw(raw: String?): TriggerMatchMode = when (raw?.trim()?.lowercase()) {
            "exact" -> EXACT
            "end" -> END
            "any" -> ANY
            else -> START
        }
    }
}

/**
 * Exact character span of a matched dynamic trigger inside the input field so Kotlin can
 * strip ONLY `[matchStart, matchEnd)` and keep surrounding draft text intact.
 */
internal data class TriggerSpan(
    val trigger: String,
    val matchStart: Int,
    val matchEnd: Int,
    val before: String,
    val after: String,
    val argsText: String,
    val raw: String
)

internal object TriggerSpanMatcher {
    fun match(
        text: String,
        trigger: String,
        mode: TriggerMatchMode,
        suffix: String?
    ): TriggerSpan? {
        if (trigger.isEmpty() || text.isEmpty()) return null
        val closer = suffix?.takeIf { it.isNotEmpty() }
        return when (mode) {
            TriggerMatchMode.EXACT -> {
                if (closer == null) {
                    if (text == trigger) {
                        TriggerSpan(trigger, 0, text.length, "", "", "", text)
                    } else null
                } else {
                    matchFromStart(text, trigger, closer, requireFullEnd = true)
                }
            }
            TriggerMatchMode.START -> {
                if (closer == null) {
                    if (text.startsWith(trigger) && isTriggerBoundary(text, trigger.length)) {
                        // Immediate fire on exact trigger completion (or start with trailing draft).
                        val after = text.substring(trigger.length)
                        TriggerSpan(trigger, 0, trigger.length, "", after, "", trigger)
                    } else null
                } else {
                    matchFromStart(text, trigger, closer, requireFullEnd = false)
                }
            }
            TriggerMatchMode.END -> {
                if (closer == null) {
                    if (text.endsWith(trigger)) {
                        val start = text.length - trigger.length
                        val before = text.substring(0, start)
                        TriggerSpan(trigger, start, text.length, before, "", before, trigger)
                    } else null
                } else {
                    if (!text.endsWith(closer)) return null
                    val start = text.lastIndexOf(trigger)
                    if (start < 0) return null
                    val argsStart = start + trigger.length
                    val endIdx = text.length - closer.length
                    if (endIdx < argsStart) return null
                    if (endIdx > argsStart && !text[argsStart].isWhitespace()) return null
                    val args = text.substring(argsStart, endIdx).removePrefix(" ")
                    TriggerSpan(
                        trigger = trigger,
                        matchStart = start,
                        matchEnd = text.length,
                        before = text.substring(0, start),
                        after = "",
                        argsText = args,
                        raw = text.substring(start, text.length)
                    )
                }
            }
            TriggerMatchMode.ANY -> {
                if (closer == null) {
                    val idx = text.lastIndexOf(trigger)
                    if (idx < 0) return null
                    if (idx > 0 && !text[idx - 1].isWhitespace()) return null
                    val end = idx + trigger.length
                    if (!isTriggerBoundary(text, end)) return null
                    TriggerSpan(
                        trigger = trigger,
                        matchStart = idx,
                        matchEnd = end,
                        before = text.substring(0, idx),
                        after = text.substring(end),
                        argsText = "",
                        raw = trigger
                    )
                } else {
                    var searchFrom = 0
                    var best: TriggerSpan? = null
                    while (searchFrom <= text.length - trigger.length) {
                        val idx = text.indexOf(trigger, startIndex = searchFrom)
                        if (idx < 0) break
                        searchFrom = idx + 1
                        if (idx > 0 && !text[idx - 1].isWhitespace()) continue
                        val argsStart = idx + trigger.length
                        val closeIdx = text.indexOf(closer, startIndex = argsStart)
                        if (closeIdx < 0) continue
                        if (closeIdx > argsStart && !text[argsStart].isWhitespace()) continue
                        val end = closeIdx + closer.length
                        val args = text.substring(argsStart, closeIdx).removePrefix(" ")
                        best = TriggerSpan(
                            trigger = trigger,
                            matchStart = idx,
                            matchEnd = end,
                            before = text.substring(0, idx),
                            after = text.substring(end),
                            argsText = args,
                            raw = text.substring(idx, end)
                        )
                    }
                    best
                }
            }
        }
    }

    private fun matchFromStart(
        text: String,
        trigger: String,
        closer: String,
        requireFullEnd: Boolean
    ): TriggerSpan? {
        if (!text.startsWith(trigger)) return null
        val argsStart = trigger.length
        val closeIdx = if (requireFullEnd) {
            if (!text.endsWith(closer)) return null
            text.length - closer.length
        } else {
            text.indexOf(closer, startIndex = argsStart)
        }
        if (closeIdx < argsStart) return null
        if (closeIdx > argsStart && !text[argsStart].isWhitespace()) return null
        val end = closeIdx + closer.length
        val args = text.substring(argsStart, closeIdx).removePrefix(" ")
        return TriggerSpan(
            trigger = trigger,
            matchStart = 0,
            matchEnd = end,
            before = "",
            after = text.substring(end),
            argsText = args,
            raw = text.substring(0, end)
        )
    }

    private fun isTriggerBoundary(text: String, endIdx: Int): Boolean =
        endIdx >= text.length || text[endIdx].isWhitespace()

    /** Removes `[matchStart, matchEnd)` and collapses a single double-space at the seam. */
    fun stripSpan(before: String, after: String): Pair<String, Int> = when {
        before.isEmpty() && after.startsWith(" ") -> after.substring(1) to 0
        after.isEmpty() -> before to before.length
        before.endsWith(" ") && after.startsWith(" ") -> (before + after.substring(1)) to before.length
        else -> (before + after) to before.length
    }
}

internal object InputSafetyHelper {
    /**
     * Allows automatic `ctx.insert()` / `ctx.send()` only when the input box has no new user
     * text beyond [expectedInputText] (or is empty / showing hint text).
     */
    fun canAutoWriteInput(
        currentText: String,
        expectedInputText: String?,
        showingHint: Boolean
    ): Boolean {
        if (showingHint || currentText.isEmpty()) return true
        return expectedInputText != null && currentText == expectedInputText
    }

    /**
     * Treats placeholder hint text as empty even when an app exposes `hintText` through
     * `node.text` with `isShowingHintText == false` or omits `hintText` while empty.
     */
    fun resolveEffectiveInputText(
        text: String,
        showingHint: Boolean,
        nodeHint: String?,
        knownHint: String? = null
    ): String {
        if (showingHint || text.isEmpty()) return ""
        val normalizedText = normalizeHint(text)
        val normNodeHint = nodeHint?.let(::normalizeHint)
        if (!normNodeHint.isNullOrEmpty() && normalizedText == normNodeHint) return ""
        val normKnownHint = knownHint?.let(::normalizeHint)
        if (!normKnownHint.isNullOrEmpty() && normalizedText == normKnownHint) return ""
        return text
    }

    private fun normalizeHint(value: String): String =
        value.replace('\u00A0', ' ').trim()

    /** Inserts [replacement] at the stripped span seam while preserving surrounding draft text. */
    fun insertAtSpan(before: String, after: String, replacement: String): String {
        val cleanBefore = before
        val cleanAfter = after
        return when {
            cleanBefore.isEmpty() && cleanAfter.isEmpty() -> replacement
            cleanBefore.isEmpty() -> {
                val trimAfter = cleanAfter.removePrefix(" ")
                if (trimAfter.isEmpty()) replacement else "$replacement $trimAfter"
            }
            cleanAfter.isEmpty() -> cleanBefore + replacement
            else -> {
                val left = if (cleanBefore.endsWith(" ")) cleanBefore else "$cleanBefore "
                val right = if (cleanAfter.startsWith(" ")) cleanAfter else " $cleanAfter"
                left + replacement + right
            }
        }
    }
}

/**
 * Live mutable state for a currently running dynamic command invocation (`ctx`).
 * Exposed to Lua via metatable getters so loops can inspect `ctx.context_changed` live.
 */
internal class SessionLiveState(
    val sessionId: String,
    val originPackage: String,
    val fingerprint: ChatFingerprint,
    val originBefore: String,
    val originAfter: String,
    @Volatile var expectedInputText: String?,
    val autoCleared: Boolean
) {
    val contextChanged = AtomicBoolean(false)
    val calledAction = AtomicBoolean(false)
    val markedDone = AtomicBoolean(false)
    val consumedSpan = AtomicBoolean(false)
}

internal enum class SessionStatus {
    RUNNING,
    READY
}

/**
 * Immutable session metadata captured at command trigger time.
 * Contains no raw chat history or deferred output text.
 */
internal data class BotSession(
    val id: String,
    val notificationId: Int,
    val moduleId: String,
    val commandName: String,
    val trigger: String,
    val originPackage: String,
    val originWindowId: Int,
    val originSourceId: String,
    val fingerprint: ChatFingerprint,
    val replyKey: String? = null,
    val replyMetaJson: String? = null,
    val createdAtMs: Long,
    val parentSessionId: String? = null,
    val allowSendAction: Boolean = false
) {
    val hasReplyContext: Boolean
        get() = !replyMetaJson.isNullOrBlank() || !replyKey.isNullOrBlank()
}

internal data class SessionRecord(
    val session: BotSession,
    val status: SessionStatus,
    val resultText: String? = null,
    val completedAtMs: Long? = null,
    val expiresAtMs: Long? = null,
    val payloadBytes: Long = 0L
)

internal sealed class ForegroundPlan {
    object None : ForegroundPlan()
    data class Single(val record: SessionRecord) : ForegroundPlan()
    data class Merge(val records: List<SessionRecord>, val joinedText: String) : ForegroundPlan()
    data class PopOldest(val record: SessionRecord, val totalCount: Int) : ForegroundPlan()
}

internal data class ForegroundPlanResult(
    val plan: ForegroundPlan,
    val skippedAmbiguous: Int = 0,
    val runningMatching: Int = 0,
    val skippedDisallowed: Int = 0
)

/**
 * Pure FIFO planner for `${prefix}fg`.
 * - Pulls only `STRONG`-matching `READY` sessions ordered FIFO by creation time.
 * - 1 job -> [ForegroundPlan.Single] (full Step 11 `Insert` flow).
 * - 2+ plain jobs with no reply reference -> [ForegroundPlan.Merge] separated by `"\n\n---\n\n"`.
 * - 2+ jobs where any has a reply reference -> [ForegroundPlan.PopOldest] (`1/N inserted`).
 * - Tracks ambiguous and running jobs for the current chat so the service can toast clearly.
 */
internal object SessionForegroundPlanner {
    const val MERGE_SEPARATOR = "\n\n---\n\n"

    fun plan(
        records: List<SessionRecord>,
        currentFingerprint: ChatFingerprint,
        currentWindowId: Int = -1,
        currentSourceId: String? = null,
        isModuleAllowed: (moduleId: String, pkg: String) -> Boolean = { _, _ -> true }
    ): ForegroundPlanResult {
        val strongReady = ArrayList<SessionRecord>()
        var skippedAmbiguous = 0
        var runningMatching = 0
        var skippedDisallowed = 0

        for (record in records) {
            val session = record.session
            if (session.originPackage != currentFingerprint.packageName) continue
            if (record.status == SessionStatus.RUNNING) {
                val sameChat = if (session.fingerprint.hasStructure && currentFingerprint.hasStructure) {
                    ChatFingerprintMatcher.hasSameIdentity(session.fingerprint, currentFingerprint)
                } else {
                    val windowOk = session.originWindowId == -1 || currentWindowId == -1 ||
                        session.originWindowId == currentWindowId
                    windowOk && (currentSourceId.isNullOrBlank() || session.originSourceId == currentSourceId)
                }
                if (sameChat) runningMatching++
                continue
            }
            if (record.status != SessionStatus.READY || record.resultText == null) continue

            val match = ChatFingerprintMatcher.compare(
                origin = session.fingerprint,
                current = currentFingerprint,
                originWindowId = session.originWindowId,
                currentWindowId = currentWindowId,
                originSourceId = session.originSourceId,
                currentSourceId = currentSourceId
            )
            when (match) {
                ContextMatch.STRONG -> {
                    if (!isModuleAllowed(session.moduleId, session.originPackage)) {
                        skippedDisallowed++
                    } else {
                        strongReady.add(record)
                    }
                }
                ContextMatch.AMBIGUOUS -> skippedAmbiguous++
                ContextMatch.MISMATCH -> Unit
            }
        }

        strongReady.sortWith(
            compareBy<SessionRecord>(
                { it.session.createdAtMs },
                { it.completedAtMs ?: Long.MAX_VALUE },
                { it.session.notificationId }
            )
        )

        val plan = when {
            strongReady.isEmpty() -> ForegroundPlan.None
            strongReady.size == 1 -> ForegroundPlan.Single(strongReady[0])
            strongReady.none { it.session.hasReplyContext } -> ForegroundPlan.Merge(
                records = strongReady,
                joinedText = strongReady.joinToString(MERGE_SEPARATOR) { it.resultText.orEmpty() }
            )
            else -> ForegroundPlan.PopOldest(
                record = strongReady[0],
                totalCount = strongReady.size
            )
        }
        return ForegroundPlanResult(
            plan = plan,
            skippedAmbiguous = skippedAmbiguous,
            runningMatching = runningMatching,
            skippedDisallowed = skippedDisallowed
        )
    }
}

/**
 * Process-local RAM-only store for active and deferred module sessions.
 *
 * Security invariants:
 * - Never writes payloads to disk or `cacheDir`.
 * - [discard] removes the record immediately so GC can reclaim deferred text.
 * - Never auto-resumes deferred actions or auto-clicks Send.
 */
internal class SessionManager(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    private val lock = Any()
    private val nextNotificationId = AtomicInteger(INITIAL_NOTIFICATION_ID)
    private val sessions = LinkedHashMap<String, SessionRecord>()
    private val liveStates = LinkedHashMap<String, SessionLiveState>()
    @Volatile
    private var insertHandler: ((String) -> Boolean)? = null
    @Volatile
    private var sendHandler: ((String) -> Boolean)? = null

    fun createSession(
        moduleId: String,
        commandName: String,
        trigger: String,
        originPackage: String,
        originWindowId: Int,
        originSourceId: String,
        fingerprint: ChatFingerprint,
        replyKey: String? = null,
        replyMetaJson: String? = null,
        parentSessionId: String? = null,
        allowSendAction: Boolean = false
    ): BotSession {
        val session = BotSession(
            id = idGenerator(),
            notificationId = nextNotificationId.getAndIncrement(),
            moduleId = moduleId,
            commandName = commandName,
            trigger = trigger,
            originPackage = originPackage,
            originWindowId = originWindowId,
            originSourceId = originSourceId,
            fingerprint = fingerprint,
            replyKey = replyKey,
            replyMetaJson = replyMetaJson,
            createdAtMs = clockMs(),
            parentSessionId = parentSessionId,
            allowSendAction = allowSendAction
        )
        synchronized(lock) {
            sessions[session.id] = SessionRecord(
                session = session,
                status = SessionStatus.RUNNING
            )
        }
        return session
    }

    fun markReady(
        sessionId: String,
        resultText: String,
        expiresAtMs: Long? = null,
        payloadBytes: Long = RamPolicy.estimateStringBytes(resultText)
    ): SessionRecord? = synchronized(lock) {
        val existing = sessions[sessionId] ?: return null
        val updated = existing.copy(
            status = SessionStatus.READY,
            resultText = resultText,
            completedAtMs = clockMs(),
            expiresAtMs = expiresAtMs,
            payloadBytes = payloadBytes.coerceAtLeast(0L)
        )
        sessions[sessionId] = updated
        updated
    }

    fun updateReadyResult(
        sessionId: String,
        resultText: String,
        expiresAtMs: Long? = null,
        payloadBytes: Long = RamPolicy.estimateStringBytes(resultText)
    ): SessionRecord? = synchronized(lock) {
        val existing = sessions[sessionId] ?: return null
        if (existing.status != SessionStatus.READY) return null
        val updated = existing.copy(
            resultText = resultText,
            completedAtMs = clockMs(),
            expiresAtMs = expiresAtMs,
            payloadBytes = payloadBytes.coerceAtLeast(0L)
        )
        sessions[sessionId] = updated
        updated
    }

    fun get(sessionId: String): SessionRecord? = synchronized(lock) {
        sessions[sessionId]
    }

    fun getReadyResult(sessionId: String): Pair<BotSession, String>? = synchronized(lock) {
        val record = sessions[sessionId] ?: return null
        if (record.status != SessionStatus.READY) return null
        val exp = record.expiresAtMs
        if (exp != null && clockMs() >= exp) {
            return null
        }
        val text = record.resultText ?: return null
        record.session to text
    }

    fun discard(sessionId: String): SessionRecord? = synchronized(lock) {
        liveStates.remove(sessionId)
        sessions.remove(sessionId)
    }

    fun registerLiveState(state: SessionLiveState) = synchronized(lock) {
        liveStates[state.sessionId] = state
    }

    fun removeLiveState(sessionId: String) = synchronized(lock) {
        liveStates.remove(sessionId)
    }

    fun getLiveState(sessionId: String): SessionLiveState? = synchronized(lock) {
        liveStates[sessionId]
    }

    fun liveStatesForPackage(packageName: String): List<SessionLiveState> = synchronized(lock) {
        liveStates.values.filter { it.originPackage == packageName }
    }

    fun onActivePackageChanged(activePackage: String?) = synchronized(lock) {
        for (state in liveStates.values) {
            if (activePackage != null && state.originPackage != activePackage) {
                state.contextChanged.set(true)
            }
        }
    }

    fun hasAnyLiveState(): Boolean = synchronized(lock) {
        liveStates.isNotEmpty()
    }

    fun hasReadyForPackage(packageName: String): Boolean = synchronized(lock) {
        sessions.values.any {
            it.status == SessionStatus.READY && it.session.originPackage == packageName
        }
    }

    fun listRecords(): List<SessionRecord> = synchronized(lock) {
        sessions.values.toList()
    }

    fun totalPayloadBytes(): Long = synchronized(lock) {
        var sum = 0L
        for (record in sessions.values) {
            if (record.status == SessionStatus.READY) {
                sum += record.payloadBytes
            }
        }
        sum
    }

    fun modulePayloadBytes(moduleId: String): Long = synchronized(lock) {
        var sum = 0L
        for (record in sessions.values) {
            if (record.status == SessionStatus.READY && record.session.moduleId == moduleId) {
                sum += record.payloadBytes
            }
        }
        sum
    }

    fun nextExpiryDelayMs(): Long? = synchronized(lock) {
        val now = clockMs()
        var minExpiry: Long? = null
        for (record in sessions.values) {
            val exp = record.expiresAtMs ?: continue
            if (minExpiry == null || exp < minExpiry) {
                minExpiry = exp
            }
        }
        minExpiry?.let { (it - now).coerceAtLeast(0L) }
    }

    fun sweepExpired(): List<SessionRecord> = synchronized(lock) {
        val now = clockMs()
        val expired = ArrayList<SessionRecord>()
        val it = sessions.entries.iterator()
        while (it.hasNext()) {
            val record = it.next().value
            val exp = record.expiresAtMs
            if (record.status == SessionStatus.READY && exp != null && now >= exp) {
                expired.add(record)
                it.remove()
            }
        }
        expired
    }

    fun evictSmallOverCap(
        maxSmallCount: Int,
        isLarge: (Long) -> Boolean
    ): List<SessionRecord> = synchronized(lock) {
        val smallReady = sessions.values
            .filter { it.status == SessionStatus.READY && !isLarge(it.payloadBytes) }
            .sortedWith(
                compareBy<SessionRecord>(
                    { it.completedAtMs ?: it.session.createdAtMs },
                    { it.session.notificationId }
                )
            )
        val overflow = smallReady.size - maxSmallCount.coerceAtLeast(0)
        if (overflow <= 0) return emptyList()
        val removed = ArrayList<SessionRecord>(overflow)
        for (i in 0 until overflow) {
            sessions.remove(smallReady[i].session.id)?.let { removed.add(it) }
        }
        removed
    }

    fun evictOverModuleQuota(
        moduleId: String,
        maxModuleBytes: Long,
        externalModuleBytes: Long = 0L
    ): List<SessionRecord> = synchronized(lock) {
        val cap = maxModuleBytes.coerceAtLeast(0L)
        var used = externalModuleBytes + modulePayloadBytesLocked(moduleId)
        if (used <= cap) return emptyList()
        val candidates = sessions.values
            .filter { it.status == SessionStatus.READY && it.session.moduleId == moduleId }
            .sortedWith(
                compareBy<SessionRecord>(
                    { it.completedAtMs ?: it.session.createdAtMs },
                    { it.session.notificationId }
                )
            )
        val removed = ArrayList<SessionRecord>()
        for (record in candidates) {
            if (used <= cap) break
            sessions.remove(record.session.id)?.let {
                removed.add(it)
                used -= it.payloadBytes
            }
        }
        removed
    }

    fun evictOverGlobalQuota(
        maxGlobalBytes: Long,
        externalGlobalBytes: Long = 0L
    ): List<SessionRecord> = synchronized(lock) {
        val cap = maxGlobalBytes.coerceAtLeast(0L)
        var used = externalGlobalBytes + totalPayloadBytesLocked()
        if (used <= cap) return emptyList()
        val candidates = sessions.values
            .filter { it.status == SessionStatus.READY }
            .sortedWith(
                compareBy<SessionRecord>(
                    { it.completedAtMs ?: it.session.createdAtMs },
                    { it.session.notificationId }
                )
            )
        val removed = ArrayList<SessionRecord>()
        for (record in candidates) {
            if (used <= cap) break
            sessions.remove(record.session.id)?.let {
                removed.add(it)
                used -= it.payloadBytes
            }
        }
        removed
    }

    fun discardReady(predicate: (SessionRecord) -> Boolean = { true }): List<SessionRecord> =
        synchronized(lock) {
            val removed = ArrayList<SessionRecord>()
            val it = sessions.entries.iterator()
            while (it.hasNext()) {
                val record = it.next().value
                if (record.status == SessionStatus.READY && predicate(record)) {
                    removed.add(record)
                    it.remove()
                }
            }
            removed
        }

    fun formatJobsSummary(): String = synchronized(lock) {
        var running = 0
        var ready = 0
        for (record in sessions.values) {
            when (record.status) {
                SessionStatus.RUNNING -> running++
                SessionStatus.READY -> ready++
            }
        }
        if (running == 0 && ready == 0) {
            "No active jobs"
        } else {
            "Jobs: $running running, $ready ready"
        }
    }

    fun count(): Int = synchronized(lock) {
        sessions.size
    }

    fun clearAll(): List<SessionRecord> = synchronized(lock) {
        val removed = sessions.values.toList()
        sessions.clear()
        liveStates.clear()
        removed
    }

    fun attachInsertHandler(handler: (String) -> Boolean) {
        insertHandler = handler
    }

    fun detachInsertHandler(handler: (String) -> Boolean) {
        if (insertHandler === handler) {
            insertHandler = null
        }
    }

    fun requestInsert(sessionId: String): Boolean {
        val handler = insertHandler ?: return false
        return handler(sessionId)
    }

    fun attachSendHandler(handler: (String) -> Boolean) {
        sendHandler = handler
    }

    fun detachSendHandler(handler: (String) -> Boolean) {
        if (sendHandler === handler) {
            sendHandler = null
        }
    }

    fun requestSend(sessionId: String): Boolean {
        val handler = sendHandler ?: return false
        return handler(sessionId)
    }

    private fun totalPayloadBytesLocked(): Long {
        var sum = 0L
        for (record in sessions.values) {
            if (record.status == SessionStatus.READY) sum += record.payloadBytes
        }
        return sum
    }

    private fun modulePayloadBytesLocked(moduleId: String): Long {
        var sum = 0L
        for (record in sessions.values) {
            if (record.status == SessionStatus.READY && record.session.moduleId == moduleId) {
                sum += record.payloadBytes
            }
        }
        return sum
    }

    companion object {
        const val INITIAL_NOTIFICATION_ID = 10_000
    }
}
