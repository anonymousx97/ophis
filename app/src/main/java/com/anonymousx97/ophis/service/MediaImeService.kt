package com.anonymousx97.ophis.service

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.anonymousx97.ophis.service.PromptStyle
import com.anonymousx97.ophis.service.ime.Dialog
import com.anonymousx97.ophis.service.ime.ImeCommon
import com.anonymousx97.ophis.service.ime.Sticker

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
    private var activeCard: View? = null
    private var lastOrientation: Int = Configuration.ORIENTATION_UNDEFINED
    private var lastWidthDp: Int = 0
    private var lastHeightDp: Int = 0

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
        configureTransparentWindow()
        val host = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setBackgroundColor(Color.TRANSPARENT)
            PromptStyle.disableForceDarkIfSupported(this)
            visibility = if (Dialog.pendingPrompt != null) View.VISIBLE else View.GONE
        }
        promptContainer = host
        renderPromptInto(host, Dialog.pendingPrompt)
        return host
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        configureTransparentWindow()
        promptContainer?.let { renderPromptInto(it, Dialog.pendingPrompt) }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        configureTransparentWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val sizeChanged = lastOrientation != Configuration.ORIENTATION_UNDEFINED && (
            newConfig.orientation != lastOrientation ||
                newConfig.screenWidthDp != lastWidthDp ||
                newConfig.screenHeightDp != lastHeightDp
            )
        lastOrientation = newConfig.orientation
        lastWidthDp = newConfig.screenWidthDp
        lastHeightDp = newConfig.screenHeightDp
        if (sizeChanged) {
            configureTransparentWindow()
            val prompt = Dialog.pendingPrompt ?: return
            val host = promptContainer ?: return
            // Drop stale pre-rotation anchor while keeping the exact PendingPrompt instance.
            renderPromptInto(host, prompt, ignoreAnchor = true)
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        val card = activeCard
        val host = promptContainer
        if (card != null && host != null && host.visibility == View.VISIBLE && card.width > 0 && card.height > 0) {
            val loc = IntArray(2)
            card.getLocationInWindow(loc)
            outInsets.contentTopInsets = loc[1]
            outInsets.visibleTopInsets = loc[1]
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.set(loc[0], loc[1], loc[0] + card.width, loc[1] + card.height)
            return
        }
        super.onComputeInsets(outInsets)
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        val prompt = Dialog.pendingPrompt
        if (prompt != null) {
            promptContainer?.let { renderPromptInto(it, prompt) }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    requestShowSelf(InputMethodManager.SHOW_IMPLICIT)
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
            activeCard = null
            promptContainer?.let {
                it.removeAllViews()
                it.visibility = View.GONE
            }
            Dialog.complete(prompt, null)
        }
    }

    private fun configureTransparentWindow() {
        try {
            window?.window?.let { w ->
                w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                @Suppress("DEPRECATION")
                w.statusBarColor = Color.TRANSPARENT
                @Suppress("DEPRECATION")
                w.navigationBarColor = Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    w.isNavigationBarContrastEnforced = false
                    w.isStatusBarContrastEnforced = false
                }
                PromptStyle.disableForceDarkIfSupported(w.decorView)
            }
            // Clear OEM Material You backgrounds on inputArea / SoftInputWindow ancestor chain.
            var cur: View? = promptContainer
            for (depth in 0 until 8) {
                val v = cur ?: break
                v.setBackgroundColor(Color.TRANSPARENT)
                PromptStyle.disableForceDarkIfSupported(v)
                cur = v.parent as? View
            }
        } catch (_: Exception) {
        }
    }

    private fun renderPromptInto(
        host: FrameLayout,
        prompt: Dialog.PendingPrompt?,
        ignoreAnchor: Boolean = false
    ) {
        val cfg = resources.configuration
        lastOrientation = cfg.orientation
        lastWidthDp = cfg.screenWidthDp
        lastHeightDp = cfg.screenHeightDp
        activeCard = null
        host.removeAllViews()
        host.setOnApplyWindowInsetsListener(null)
        if (prompt == null) {
            host.visibility = View.GONE
            return
        }
        host.visibility = View.VISIBLE
        val card = Dialog.buildPanel(this, host, prompt, ignoreAnchor = ignoreAnchor) { choice ->
            activeCard = null
            host.removeAllViews()
            host.visibility = View.GONE
            Dialog.complete(prompt, choice)
        }
        if (card == null) {
            host.visibility = View.GONE
            Dialog.complete(prompt, null)
            return
        }
        activeCard = card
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
