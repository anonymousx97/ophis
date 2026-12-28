package com.anonymousx97.ophis.service.assistant

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.LogBuffer
import com.anonymousx97.ophis.mem.MemStore
import com.anonymousx97.ophis.py.HostBridge
import com.anonymousx97.ophis.service.MediaImeService
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Coordinates guarded `SoftKeyboardController.switchToInputMethod()` swaps (API 30+)
 * to [MediaImeService] for `InputConnectionCompat.commitContent()`, guaranteeing reversion
 * strictly back to the user's previously active IME via watchdog + persisted recovery pref.
 */
internal class ImeMediaCommiter(
    private val service: AccessibilityService,
    private val handler: Handler,
    private val appProvider: () -> OphisApp?,
    private val isDestroyed: () -> Boolean
) {
    companion object {
        private const val COMMIT_TIMEOUT_MS = 2_500L
        private const val MAX_MIME_CHARS = 128
        private const val MAX_DESC_CHARS = 80
    }

    private val swapLock = Any()

    @Volatile
    private var activePreviousIme: String? = null

    fun attachRecoveryHook() {
        MediaImeService.onRevertFallback = { prev ->
            handler.post { switchImeCompat(prev, clearPending = true) }
        }
    }

    fun detachRecoveryHook() {
        MediaImeService.onRevertFallback = null
    }

    fun recoverPendingImeIfAny() {
        val pending = MediaImeService.readPendingImeRestore(service) ?: return
        val ourIme = MediaImeService.ourImeId(service)
        val current = MediaImeService.currentDefaultImeId(service)
        if (MediaImeService.isSameIme(current, ourIme) && !MediaImeService.isSameIme(pending, ourIme)) {
            handler.post {
                val ok = switchImeCompat(pending, clearPending = true)
                LogBuffer.log("IME", "recovered pending ime ok=$ok")
            }
        } else {
            MediaImeService.clearPendingImeRestore(service)
        }
    }

    fun forceRevertIfActive() {
        MediaImeService.pendingCommit = null
        val prev = activePreviousIme ?: MediaImeService.readPendingImeRestore(service) ?: return
        activePreviousIme = null
        val ourIme = MediaImeService.ourImeId(service)
        if (!MediaImeService.isSameIme(prev, ourIme)) {
            handler.post { switchImeCompat(prev, clearPending = true) }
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
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return HostBridge.errJson(HostBridge.CODE_MAIN_THREAD, "main_thread")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return HostBridge.errJson(HostBridge.CODE_ACTION_FAILED, "unsupported_api")
        }
        val cleanMime = mimeType.trim().take(MAX_MIME_CHARS)
        if (cleanMime.isEmpty() || !MemStore.isValidId(memId)) {
            return HostBridge.errJson(HostBridge.CODE_INVALID_ARGS, "invalid_args")
        }
        val memEntry = app.memStore.get(memId)
            ?: return HostBridge.errJson(HostBridge.CODE_MEM_NOT_FOUND, "mem entry missing or expired")
        LogBuffer.log("IME", "prepare mime=$cleanMime bytes=${memEntry.sizeBytes}")
        if (!MediaImeService.isImeEnabled(service)) {
            return HostBridge.errJson(HostBridge.CODE_PERMISSION_DENIED, "media_ime_not_enabled")
        }
        val safePkg = targetPackage?.takeIf { it.isNotBlank() }
        if (safePkg != null) {
            val allowed = if (moduleId != null) {
                app.moduleRuntime.isModulePackageAllowed(moduleId, safePkg)
            } else {
                app.securityGuard.isAllowed(safePkg)
            }
            if (!allowed) return HostBridge.errJson(HostBridge.CODE_APP_NOT_ALLOWED, "app not allowed")
        }

        val ourIme = MediaImeService.ourImeId(service)
        synchronized(swapLock) {
            val previousIme = MediaImeService.currentDefaultImeId(service)
                ?: return HostBridge.errJson(HostBridge.CODE_ACTION_FAILED, "default_ime_unknown")
            if (MediaImeService.isSameIme(previousIme, ourIme)) {
                return HostBridge.errJson(HostBridge.CODE_ACTION_FAILED, "media_ime_is_default")
            }

            val latch = CountDownLatch(1)
            val okRef = AtomicBoolean(false)
            val reasonRef = AtomicReference<String?>("timeout")
            val mimesRef = AtomicReference<List<String>>(emptyList())
            val uri = MemStore.contentUriFor(app, memId)
            val safeDesc = description?.trim()?.take(MAX_DESC_CHARS).orEmpty().ifEmpty { "media" }

            val req = MediaImeService.PendingCommit(
                uri = uri,
                mimeType = cleanMime,
                description = safeDesc,
                targetPackage = safePkg,
                previousImeId = previousIme
            ) { ok, reason, acceptedMimes ->
                okRef.set(ok)
                reasonRef.set(reason)
                mimesRef.set(acceptedMimes)
                latch.countDown()
            }

            activePreviousIme = previousIme
            MediaImeService.savePendingImeRestore(service, previousIme)
            MediaImeService.pendingCommit = req

            val switched = AtomicBoolean(false)
            val switchLatch = CountDownLatch(1)
            handler.post {
                try {
                    switched.set(switchImeCompat(ourIme, clearPending = false))
                } finally {
                    switchLatch.countDown()
                }
            }
            val switchDone = try {
                switchLatch.await(1_000L, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            if (!switchDone || !switched.get()) {
                MediaImeService.pendingCommit = null
                activePreviousIme = null
                MediaImeService.clearPendingImeRestore(service)
                return HostBridge.errJson(HostBridge.CODE_ACTION_FAILED, "ime_switch_failed")
            }

            try {
                latch.await(COMMIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                MediaImeService.pendingCommit = null
                activePreviousIme = null
                val revertLatch = CountDownLatch(1)
                handler.post {
                    try {
                        val reverted = switchImeCompat(previousIme, clearPending = true)
                        LogBuffer.log("IME", "reverted ok=$reverted")
                    } finally {
                        revertLatch.countDown()
                    }
                }
                try {
                    revertLatch.await(1_000L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }

            val mimesArr = JSONArray().apply { mimesRef.get().forEach { put(it) } }
            return if (okRef.get()) {
                HostBridge.okJson(JSONObject().put("committed", true).put("accepted_mimes", mimesArr))
            } else {
                JSONObject()
                    .put("ok", false)
                    .put("code", mapReasonCode(reasonRef.get()))
                    .put("reason", reasonRef.get() ?: "commit_failed")
                    .put("accepted_mimes", mimesArr)
                    .toString()
            }
        }
    }

    private fun switchImeCompat(targetImeId: String, clearPending: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val ok = try {
            service.softKeyboardController.switchToInputMethod(targetImeId)
        } catch (e: Exception) {
            LogBuffer.log("IME", "switch exc=${e.javaClass.simpleName}")
            false
        }
        if (clearPending && ok) {
            MediaImeService.clearPendingImeRestore(service)
        }
        return ok
    }

    private fun mapReasonCode(reason: String?): String = when (reason) {
        "password_field" -> HostBridge.CODE_PASSWORD_BLOCKED
        "target_mismatch" -> HostBridge.CODE_APP_NOT_ALLOWED
        else -> HostBridge.CODE_ACTION_FAILED
    }
}
