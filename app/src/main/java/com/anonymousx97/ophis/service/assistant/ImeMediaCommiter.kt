package com.anonymousx97.ophis.service.assistant

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.LogBuffer
import com.anonymousx97.ophis.py.HostBridge
import com.anonymousx97.ophis.service.MediaImeService
import com.anonymousx97.ophis.service.PromptStyle
import com.anonymousx97.ophis.service.SnapshotBounds
import com.anonymousx97.ophis.service.ime.Dialog
import com.anonymousx97.ophis.service.ime.ImeCommon
import com.anonymousx97.ophis.service.ime.Sticker

/**
 * Coordinates guarded `MediaImeService` swaps by delegating to `service/ime/`
 * ([Sticker] for media/stickers, [Dialog] for docked Ophis confirmation panels).
 */
internal class ImeMediaCommiter(
    private val service: AccessibilityService,
    private val handler: Handler,
    private val appProvider: () -> OphisApp?,
    private val isDestroyed: () -> Boolean
) {
    private val swapLock = Any()

    @Volatile
    private var activePreviousIme: String? = null

    @Volatile
    private var nextPromptAnchor: PromptStyle.PromptAnchor? = null

    /** Supplies the screen-space input & host window anchor for the next [showPrompt] call. */
    fun setNextAnchor(bounds: SnapshotBounds?) {
        nextPromptAnchor = bounds?.let { PromptStyle.PromptAnchor(input = it, window = null, isFloating = false) }
    }

    fun setNextPromptAnchor(anchor: PromptStyle.PromptAnchor?) {
        nextPromptAnchor = anchor
    }

    fun peekNextPromptAnchor(): PromptStyle.PromptAnchor? = nextPromptAnchor

    fun attachRecoveryHook() {
        MediaImeService.onRevertFallback = { prev ->
            handler.post { ImeCommon.switchImeCompat(service, prev, clearPending = true) }
        }
    }

    fun detachRecoveryHook() {
        MediaImeService.onRevertFallback = null
    }

    fun recoverPendingImeIfAny() {
        val pending = ImeCommon.readPendingImeRestore(service) ?: return
        val ourIme = ImeCommon.ourImeId(service)
        val current = ImeCommon.currentDefaultImeId(service)
        if (ImeCommon.isSameIme(current, ourIme) && !ImeCommon.isSameIme(pending, ourIme)) {
            handler.post {
                val ok = ImeCommon.switchImeCompat(service, pending, clearPending = true)
                LogBuffer.log("IME", "recovered pending ime ok=$ok")
            }
        } else {
            ImeCommon.clearPendingImeRestore(service)
        }
    }

    fun forceRevertIfActive() {
        Sticker.pendingCommit = null
        Dialog.pendingPrompt = null
        val prev = activePreviousIme ?: ImeCommon.readPendingImeRestore(service) ?: return
        activePreviousIme = null
        if (!ImeCommon.isSameIme(prev, ImeCommon.ourImeId(service))) {
            handler.post { ImeCommon.switchImeCompat(service, prev, clearPending = true) }
        }
    }

    fun commitMedia(
        moduleId: String?,
        memId: String,
        mimeType: String,
        targetPackage: String?,
        description: String?
    ): String {
        val app = appProvider() ?: return HostBridge.errJson(HostBridge.CODE_SERVICE_DISCONNECTED, "service_disconnected")
        if (isDestroyed() || app.securityGuard.isPaused()) {
            return HostBridge.errJson(HostBridge.CODE_PAUSED, "paused")
        }
        return Sticker.commitMedia(
            service = service,
            handler = handler,
            app = app,
            swapLock = swapLock,
            onActiveImeChanged = { activePreviousIme = it },
            moduleId = moduleId,
            memId = memId,
            mimeType = mimeType,
            targetPackage = targetPackage,
            description = description
        )
    }

    fun showPrompt(
        specJson: String,
        isPaused: () -> Boolean,
        anchor: SnapshotBounds? = null
    ): Pair<Boolean, String?> {
        val resolvedAnchor = anchor ?: nextPromptAnchor?.input
        nextPromptAnchor = null
        if (isDestroyed() || isPaused()) return true to null
        return Dialog.showPrompt(
            service = service,
            handler = handler,
            swapLock = swapLock,
            onActiveImeChanged = { activePreviousIme = it },
            specJson = specJson,
            anchor = resolvedAnchor,
            isPaused = isPaused
        )
    }
}
