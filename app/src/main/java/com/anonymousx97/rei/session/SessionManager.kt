package com.anonymousx97.rei.session

import com.anonymousx97.rei.manager.RamPolicy
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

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
