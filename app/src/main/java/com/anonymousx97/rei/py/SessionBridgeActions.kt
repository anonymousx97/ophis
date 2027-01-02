package com.anonymousx97.rei.py

import com.anonymousx97.rei.service.ScreenshotCaptureResult
import com.anonymousx97.rei.service.SnapshotBounds
import org.json.JSONArray

/**
 * Backend callbacks wired by `AssistantService` / `ReiApp` into [HostBridge].
 * Defaults fail closed until attached.
 */
internal interface SessionBridgeActions {
    fun captureScreenshot(
        bounds: SnapshotBounds?,
        moduleId: String?,
        quality: Int
    ): ScreenshotCaptureResult = ScreenshotCaptureResult.Error(HostBridge.CODE_SERVICE_DISCONNECTED)

    fun memShareUri(moduleId: String?, memId: String, targetPackage: String?): Pair<String?, String?> =
        null to HostBridge.CODE_SERVICE_DISCONNECTED

    fun memShareIntent(moduleId: String?, memId: String, targetPackage: String?, caption: String?): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun memRenderCard(moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun nowPlaying(moduleId: String?, includeArt: Boolean): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun imeCommitMedia(
        moduleId: String?,
        memId: String,
        mimeType: String,
        targetPackage: String?,
        description: String?
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun imeCommitMediaSuspend(
        moduleId: String?,
        memId: String,
        mimeType: String,
        targetPackage: String?,
        description: String?
    ): String = imeCommitMedia(moduleId, memId, mimeType, targetPackage, description)

    fun clipboardSet(moduleId: String?, sessionId: String?, text: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun clipboardSetSuspend(moduleId: String?, sessionId: String?, text: String): String =
        clipboardSet(moduleId, sessionId, text)

    fun clipboardLast(): String? = null

    fun jobsSummary(): String = "No active jobs"

    fun toast(message: String) {}

    fun ctxIsSameChat(moduleId: String?, sessionId: String): String =
        HostBridge.okJson("MISMATCH")

    fun ctxIsContextChanged(sessionId: String): Boolean = true

    fun ctxInsert(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun ctxInsertSuspend(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean
    ): String = ctxInsert(moduleId, sessionId, text, clearInput, markDone)

    fun ctxSend(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        replyOverrideJson: String?,
        confirm: Boolean = true
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun ctxSendSuspend(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        replyOverrideJson: String?,
        confirm: Boolean = true
    ): String = ctxSend(moduleId, sessionId, text, clearInput, markDone, replyOverrideJson, confirm)

    fun ctxNotify(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        editId: String?
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun ctxNotifySuspend(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        editId: String?
    ): String = ctxNotify(moduleId, sessionId, text, clearInput, markDone, editId)

    fun ctxClearInput(moduleId: String?, sessionId: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun ctxClearInputSuspend(moduleId: String?, sessionId: String): String =
        ctxClearInput(moduleId, sessionId)

    fun ctxSetText(moduleId: String?, sessionId: String, text: String, undoText: String?): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun ctxSetTextSuspend(moduleId: String?, sessionId: String, text: String, undoText: String?): String =
        ctxSetText(moduleId, sessionId, text, undoText)

    fun ctxPaste(moduleId: String?, sessionId: String, keepPrefix: String, undoText: String?): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun ctxPasteSuspend(moduleId: String?, sessionId: String, keepPrefix: String, undoText: String?): String =
        ctxPaste(moduleId, sessionId, keepPrefix, undoText)

    fun ctxUndo(moduleId: String?, sessionId: String, currentText: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun ctxUndoSuspend(moduleId: String?, sessionId: String, currentText: String): String =
        ctxUndo(moduleId, sessionId, currentText)

    fun ctxFg(moduleId: String?, sessionId: String, precedingText: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun ctxFgSuspend(moduleId: String?, sessionId: String, precedingText: String): String =
        ctxFg(moduleId, sessionId, precedingText)

    fun ctxDisplay(sessionId: String, text: String, current: Double, total: Double) {}

    fun ctxDisplayHide(sessionId: String) {}

    fun ctxCommitSend(
        ownerId: String,
        moduleId: String?,
        sessionId: String,
        sendRef: Int,
        expectedText: String
    ): String = HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun ctxCommitSendSuspend(
        ownerId: String,
        moduleId: String?,
        sessionId: String,
        sendRef: Int,
        expectedText: String
    ): String = ctxCommitSend(ownerId, moduleId, sessionId, sendRef, expectedText)

    fun showNotification(moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun cancelNotification(notifId: Int): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun showDialog(moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    suspend fun showDialogSuspend(moduleId: String?, specJson: String): String =
        showDialog(moduleId, specJson)

    fun overlayDraw(ownerId: String, moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun overlayDismiss(overlayId: String): String = HostBridge.okJson(false)

    fun overlayCanDraw(): String = HostBridge.okJson(false)

    fun leasePing(kind: String, key: String) {}

    fun jobSchedule(moduleId: String?, specJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun jobRunNow(moduleId: String?, taskId: String, argsJson: String, kwargsJson: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun jobList(): String = HostBridge.okJson(JSONArray())

    fun jobCancel(jobId: String): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun jobSetPaused(jobId: String, paused: Boolean): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun deviceControl(moduleId: String?, action: String, argJson: String?): String =
        HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")

    fun maxGlobalRamBytes(): Long? = null

    fun maxModuleRamBytes(moduleId: String): Long? = null

    fun externalGlobalRamBytes(): Long = 0L

    fun externalModuleRamBytes(moduleId: String): Long = 0L
}
