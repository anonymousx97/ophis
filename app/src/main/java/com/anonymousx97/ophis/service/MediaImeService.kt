package com.anonymousx97.ophis.service

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.anonymousx97.ophis.service.ime.Dialog
import com.anonymousx97.ophis.service.ime.ImeCommon
import com.anonymousx97.ophis.service.ime.Sticker
import org.json.JSONObject

/**
 * Thin `InputMethodService` host delegating to `service/ime/`:
 * - [Sticker]: headless `InputConnectionCompat.commitContent()` (0-height view).
 * - [Dialog]: Ophis-themed confirmation panel instead of a QWERTY keyboard.
 *
 * Always reverts strictly back to the user's previously active IME.
 */
class MediaImeService : InputMethodService() {

    private val handler = Handler(Looper.getMainLooper())
    private var promptContainer: FrameLayout? = null

    override fun onCreate() {
        super.onCreate()
        if (Sticker.pendingCommit == null && Dialog.pendingPrompt == null) {
            ImeCommon.readPendingImeRestore(this)?.let { prev -> onRevertFallback?.invoke(prev) }
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return Dialog.pendingPrompt != null
    }

    override fun onCreateInputView(): View {
        val host = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            visibility = if (Dialog.pendingPrompt != null) View.VISIBLE else View.GONE
        }
        promptContainer = host
        renderPromptInto(host, Dialog.pendingPrompt)
        return host
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        promptContainer?.let { renderPromptInto(it, Dialog.pendingPrompt) }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        val prompt = Dialog.pendingPrompt
        if (prompt != null) {
            promptContainer?.let { renderPromptInto(it, prompt) }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    requestShowSelf(InputMethodManager.SHOW_EXPLICIT)
                } else {
                    @Suppress("DEPRECATION")
                    showWindow(true)
                }
            } catch (_: Exception) {
            }
            return
        }
        val req = Sticker.pendingCommit
        if (req == null) {
            ImeCommon.readPendingImeRestore(this)?.let { prev -> onRevertFallback?.invoke(prev) }
            return
        }
        Sticker.handleStartInput(this, handler, req, attribute, currentInputConnection)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        val prompt = Dialog.pendingPrompt ?: return
        if (Dialog.canCancelOnHide(prompt)) {
            promptContainer?.let {
                it.removeAllViews()
                it.visibility = View.GONE
            }
            Dialog.complete(prompt, null)
        }
    }

    private fun renderPromptInto(host: FrameLayout, prompt: Dialog.PendingPrompt?) {
        host.removeAllViews()
        if (prompt == null) {
            host.visibility = View.GONE
            return
        }
        val spec = try {
            JSONObject(prompt.specJson)
        } catch (_: Exception) {
            Dialog.complete(prompt, null)
            return
        }
        host.visibility = View.VISIBLE
        host.addView(
            Dialog.buildPanel(this, spec) { choice ->
                host.removeAllViews()
                host.visibility = View.GONE
                Dialog.complete(prompt, choice)
            },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
    }

    companion object {
        @Volatile
        internal var onRevertFallback: ((previousImeId: String) -> Unit)? = null

        fun ourImeId(context: Context): String = ImeCommon.ourImeId(context)
        fun isImeEnabled(context: Context): Boolean = ImeCommon.isImeEnabled(context)
        fun currentDefaultImeId(context: Context): String? = ImeCommon.currentDefaultImeId(context)
        fun readPendingImeRestore(context: Context): String? = ImeCommon.readPendingImeRestore(context)
        fun clearPendingImeRestore(context: Context) = ImeCommon.clearPendingImeRestore(context)
        internal fun isSameIme(a: String?, b: String?): Boolean = ImeCommon.isSameIme(a, b)
    }
}
