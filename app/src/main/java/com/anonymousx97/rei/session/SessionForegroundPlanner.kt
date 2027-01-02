package com.anonymousx97.rei.session

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live mutable state for a currently running dynamic command invocation (`ctx`).
 * Exposed to Python/Lua handlers so loops can inspect `ctx.context_changed` live.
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
 * - 1 job -> [ForegroundPlan.Single] (full `Insert` flow).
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
