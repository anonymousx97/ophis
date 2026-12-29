package com.anonymousx97.ophis.service.ime

import android.accessibilityservice.AccessibilityService
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.LogBuffer
import com.anonymousx97.ophis.mem.MemStore
import com.anonymousx97.ophis.py.HostBridge
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Headless `InputConnectionCompat.commitContent()` flow (stickers/media) built on [ImeCommon].
 */
internal object Sticker {

    private const val COMMIT_TIMEOUT_MS = 2_500L
    private const val POST_COMMIT_DELAY_MS = 200L
    private const val MAX_MIME_CHARS = 128
    private const val MAX_DESC_CHARS = 80

    data class PendingCommit(
        val uri: Uri,
        val mimeType: String,
        val description: String,
        val targetPackage: String?,
        val previousImeId: String,
        val onDone: (ok: Boolean, reason: String?, acceptedMimes: List<String>) -> Unit
    ) {
        val completed = AtomicBoolean(false)
    }

    @Volatile
    var pendingCommit: PendingCommit? = null

    fun handleStartInput(
        context: Context,
        handler: Handler,
        req: PendingCommit,
        attribute: EditorInfo?,
        ic: InputConnection?
    ) {
        val accepted = attribute?.let { EditorInfoCompat.getContentMimeTypes(it).toList() }.orEmpty()
        if (attribute == null || ImeCommon.isPasswordInputType(attribute.inputType)) {
            finish(handler, req, ok = false, reason = "password_field", acceptedMimes = accepted, delayMs = 0L)
            return
        }
        val editorPkg = attribute.packageName
        if (!req.targetPackage.isNullOrBlank() && editorPkg != req.targetPackage) {
            finish(handler, req, ok = false, reason = "target_mismatch", acceptedMimes = accepted, delayMs = 0L)
            return
        }
        if (ic == null) {
            finish(handler, req, ok = false, reason = "no_input_connection", acceptedMimes = accepted, delayMs = 0L)
            return
        }
        if (!editorPkg.isNullOrBlank()) {
            try {
                context.grantUriPermission(editorPkg, req.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
        val committed = try {
            val clipDesc = ClipDescription(req.description, arrayOf(req.mimeType))
            val contentInfo = InputContentInfoCompat(req.uri, clipDesc, null)
            InputConnectionCompat.commitContent(
                ic,
                attribute,
                contentInfo,
                InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                null
            )
        } catch (e: Exception) {
            LogBuffer.log("IME", "commitContent exc=${e.javaClass.simpleName}")
            false
        }
        LogBuffer.log(
            "IME",
            "commit ok=$committed mime=${req.mimeType} accepted=[${accepted.joinToString(",")}]"
        )
        finish(
            handler = handler,
            req = req,
            ok = committed,
            reason = if (committed) null else "commit_rejected",
            acceptedMimes = accepted,
            delayMs = if (committed) POST_COMMIT_DELAY_MS else 0L
        )
    }

    fun commitMedia(
        service: AccessibilityService,
        handler: Handler,
        app: OphisApp,
        swapLock: Any,
        onActiveImeChanged: (String?) -> Unit,
        moduleId: String?,
        memId: String,
        mimeType: String,
        targetPackage: String?,
        description: String?
    ): String {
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
        if (!ImeCommon.isImeEnabled(service)) {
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
        val previousIme = ImeCommon.currentDefaultImeId(service)
            ?: return HostBridge.errJson(HostBridge.CODE_ACTION_FAILED, "default_ime_unknown")
        if (ImeCommon.isSameIme(previousIme, ImeCommon.ourImeId(service))) {
            return HostBridge.errJson(HostBridge.CODE_ACTION_FAILED, "media_ime_is_default")
        }

        val okRef = AtomicBoolean(false)
        val reasonRef = AtomicReference<String?>("timeout")
        val mimesRef = AtomicReference<List<String>>(emptyList())
        val uri = MemStore.contentUriFor(app, memId)
        val safeDesc = description?.trim()?.take(MAX_DESC_CHARS).orEmpty().ifEmpty { "media" }

        val started = ImeCommon.runGuardedSwap(
            service = service,
            handler = handler,
            swapLock = swapLock,
            onActiveImeChanged = onActiveImeChanged,
            timeoutMs = COMMIT_TIMEOUT_MS,
            tag = "sticker",
            onBeforeSwitch = { prev, latch ->
                pendingCommit = PendingCommit(
                    uri = uri,
                    mimeType = cleanMime,
                    description = safeDesc,
                    targetPackage = safePkg,
                    previousImeId = prev
                ) { ok, reason, acceptedMimes ->
                    okRef.set(ok)
                    reasonRef.set(reason)
                    mimesRef.set(acceptedMimes)
                    latch.countDown()
                }
            },
            onCleanup = { pendingCommit = null }
        )
        if (!started) {
            return HostBridge.errJson(HostBridge.CODE_ACTION_FAILED, "ime_switch_failed")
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

    private fun finish(
        handler: Handler,
        req: PendingCommit,
        ok: Boolean,
        reason: String?,
        acceptedMimes: List<String>,
        delayMs: Long
    ) {
        if (!req.completed.compareAndSet(false, true)) return
        if (pendingCommit === req) pendingCommit = null
        val deliver = { req.onDone(ok, reason, acceptedMimes) }
        if (delayMs > 0L) handler.postDelayed(deliver, delayMs) else deliver()
    }

    private fun mapReasonCode(reason: String?): String = when (reason) {
        "password_field" -> HostBridge.CODE_PASSWORD_BLOCKED
        "target_mismatch" -> HostBridge.CODE_APP_NOT_ALLOWED
        else -> HostBridge.CODE_ACTION_FAILED
    }
}
