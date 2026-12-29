package com.anonymousx97.ophis.service

import android.content.ClipDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import com.anonymousx97.ophis.manager.LogBuffer
import com.anonymousx97.ophis.manager.SecurityGuard
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal headless `InputMethodService` skeleton solely for `InputConnectionCompat.commitContent()`
 * (e.g. `image/webp.wasticker` stickers). Renders a 0-height view and never stays active —
 * always reverts back strictly to the user's previously configured IME via [AssistantService].
 */
class MediaImeService : InputMethodService() {

    internal data class PendingCommit(
        val uri: Uri,
        val mimeType: String,
        val description: String,
        val targetPackage: String?,
        val previousImeId: String,
        val onDone: (ok: Boolean, reason: String?, acceptedMimes: List<String>) -> Unit
    ) {
        val completed = AtomicBoolean(false)
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        // If no swap request is active when Android starts this IME (e.g. crash mid-swap),
        // ask the service layer to restore the saved user IME immediately.
        if (pendingCommit == null) {
            readPendingImeRestore(this)?.let { prev ->
                onRevertFallback?.invoke(prev)
            }
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return false
    }

    override fun onCreateInputView(): View = View(this).apply {
        layoutParams = android.view.ViewGroup.LayoutParams(0, 0)
        visibility = View.GONE
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        val req = pendingCommit
        if (req == null) {
            readPendingImeRestore(this)?.let { prev ->
                onRevertFallback?.invoke(prev)
            }
            return
        }
        val accepted = attribute?.let { EditorInfoCompat.getContentMimeTypes(it).toList() }.orEmpty()
        if (attribute == null || isPasswordInputType(attribute.inputType)) {
            finishRequest(req, ok = false, reason = "password_field", acceptedMimes = accepted, delayMs = 0L)
            return
        }
        val editorPkg = attribute.packageName
        if (!req.targetPackage.isNullOrBlank() && editorPkg != req.targetPackage) {
            finishRequest(req, ok = false, reason = "target_mismatch", acceptedMimes = accepted, delayMs = 0L)
            return
        }
        val ic = currentInputConnection
        if (ic == null) {
            finishRequest(req, ok = false, reason = "no_input_connection", acceptedMimes = accepted, delayMs = 0L)
            return
        }
        if (!editorPkg.isNullOrBlank()) {
            try {
                grantUriPermission(editorPkg, req.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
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
        finishRequest(
            req,
            ok = committed,
            reason = if (committed) null else "commit_rejected",
            acceptedMimes = accepted,
            delayMs = if (committed) POST_COMMIT_DELAY_MS else 0L
        )
    }

    private fun finishRequest(
        req: PendingCommit,
        ok: Boolean,
        reason: String?,
        acceptedMimes: List<String>,
        delayMs: Long
    ) {
        if (!req.completed.compareAndSet(false, true)) return
        if (pendingCommit === req) pendingCommit = null
        val deliver = { req.onDone(ok, reason, acceptedMimes) }
        if (delayMs > 0L) {
            handler.postDelayed(deliver, delayMs)
        } else {
            deliver()
        }
    }

    companion object {
        const val PREF_PENDING_IME_RESTORE = "pending_ime_restore"
        private const val POST_COMMIT_DELAY_MS = 200L

        @Volatile
        internal var pendingCommit: PendingCommit? = null

        @Volatile
        internal var onRevertFallback: ((previousImeId: String) -> Unit)? = null

        fun ourImeId(context: Context): String =
            ComponentName(context.applicationContext, MediaImeService::class.java).flattenToShortString()

        fun isImeEnabled(context: Context): Boolean = try {
            val imm = context.applicationContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return false
            val targetPkg = context.applicationContext.packageName
            val targetCls = MediaImeService::class.java.name
            imm.enabledInputMethodList.any { info ->
                info.packageName == targetPkg && info.serviceName == targetCls
            }
        } catch (_: Exception) {
            false
        }

        fun currentDefaultImeId(context: Context): String? = try {
            Settings.Secure.getString(
                context.applicationContext.contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD
            )?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }

        fun savePendingImeRestore(context: Context, previousImeId: String) {
            try {
                context.applicationContext
                    .getSharedPreferences(SecurityGuard.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(PREF_PENDING_IME_RESTORE, previousImeId)
                    .apply()
            } catch (_: Exception) {
            }
        }

        fun readPendingImeRestore(context: Context): String? = try {
            context.applicationContext
                .getSharedPreferences(SecurityGuard.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREF_PENDING_IME_RESTORE, null)
                ?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }

        fun clearPendingImeRestore(context: Context) {
            try {
                context.applicationContext
                    .getSharedPreferences(SecurityGuard.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove(PREF_PENDING_IME_RESTORE)
                    .apply()
            } catch (_: Exception) {
            }
        }

        internal fun isSameIme(a: String?, b: String?): Boolean {
            if (a.isNullOrBlank() || b.isNullOrBlank()) return false
            val ca = ComponentName.unflattenFromString(a)
            val cb = ComponentName.unflattenFromString(b)
            return if (ca != null && cb != null) ca == cb else a == b
        }

        private fun isPasswordInputType(inputType: Int): Boolean {
            val klass = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            return (klass == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                )) || (klass == InputType.TYPE_CLASS_NUMBER &&
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        }
    }
}
