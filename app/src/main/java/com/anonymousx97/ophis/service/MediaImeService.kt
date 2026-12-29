package com.anonymousx97.ophis.service

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.service.ime.Dialog
import com.anonymousx97.ophis.service.ime.ImeCommon
import com.anonymousx97.ophis.service.ime.Sticker

/**
 * Thin `InputMethodService` host delegating to `service/ime/`:
 * - [Sticker]: headless `InputConnectionCompat.commitContent()` (0-height view).
 * - [Dialog]: monochrome SwiftSlate confirmation panel owned completely by the IME host
 *   (form data only — zero external anchor bounds).
 *
 * Always reverts strictly back to the user's previously active IME.
 */
class MediaImeService : InputMethodService() {

    private val handler = Handler(Looper.getMainLooper())
    private var promptContainer: FrameLayout? = null
    private var activeCard: View? = null
    private var renderedPrompt: Dialog.PendingPrompt? = null
    private var lastOrientation: Int = Configuration.ORIENTATION_UNDEFINED
    private var lastWidthDp: Int = 0
    private var lastHeightDp: Int = 0
    private var lastRenderedWidthPx: Int = 0
    private val hostLayoutListener = View.OnLayoutChangeListener { v, l, _, r, _, ol, _, or, _ ->
        val newW = r - l
        if (newW > 0 && newW != (or - ol) && newW != lastRenderedWidthPx) {
            val prompt = renderedPrompt ?: return@OnLayoutChangeListener
            val host = v as? FrameLayout ?: return@OnLayoutChangeListener
            v.post {
                if (renderedPrompt === prompt && promptContainer === host && host.width != lastRenderedWidthPx) {
                    // Keep the resolved span on same-orientation width settles (e.g. taskbar/cutout);
                    // only orientation changes in onConfigurationChanged() pass ignoreSpan = true.
                    renderPromptInto(host, prompt, forceRedraw = true, ignoreSpan = false)
                }
            }
        }
    }

    override fun onCreate() {
        // Must run before super.onCreate() so InputMethodService builds SoftInputWindow with our
        // transparent theme instead of overwriting mTheme with Theme_DeviceDefault_InputMethod.
        setTheme(R.style.Theme_Ophis_Ime)
        super.onCreate()
        if (Sticker.pendingCommit == null && Dialog.pendingPrompt == null) {
            ImeCommon.readPendingImeRestore(this)?.let { prev -> onRevertFallback?.invoke(prev) }
        }
    }

    override fun onDestroy() {
        promptContainer?.removeOnLayoutChangeListener(hostLayoutListener)
        activeCard = null
        renderedPrompt = null
        promptContainer = null
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        if (Dialog.pendingPrompt?.isFloating == true) {
            win.setWindowAnimations(0)
            win.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            win.setGravity(Gravity.TOP or Gravity.START)
        } else {
            win.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            win.setGravity(Gravity.BOTTOM)
        }
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return Dialog.pendingPrompt != null
    }

    override fun onCreateInputView(): View {
        configureTransparentWindow()
        promptContainer?.removeOnLayoutChangeListener(hostLayoutListener)
        val floating = Dialog.pendingPrompt?.isFloating == true
        val host = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (renderedPrompt?.isFloating == true || Dialog.pendingPrompt?.isFloating == true) {
                    // Prevent InputMethodService's WRAP_CONTENT inputArea from collapsing the
                    // floating IME host down to the card height on API 35/36.
                    val fullW = Dialog.maxScreenWidthPx(context, MeasureSpec.getSize(widthMeasureSpec))
                    val fullH = Dialog.maxScreenHeightPx(context, resources.displayMetrics.heightPixels)
                    super.onMeasure(
                        MeasureSpec.makeMeasureSpec(fullW, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(fullH, MeasureSpec.EXACTLY)
                    )
                } else {
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }
        }.apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (floating) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setBackgroundColor(Color.TRANSPARENT)
            PromptStyle.disableForceDarkIfSupported(this)
            addOnLayoutChangeListener(hostLayoutListener)
            visibility = if (Dialog.pendingPrompt != null) View.VISIBLE else View.GONE
        }
        promptContainer = host
        renderPromptInto(host, Dialog.pendingPrompt, forceRedraw = true)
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
        promptContainer?.post { configureTransparentWindow() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val orientationChanged = lastOrientation != Configuration.ORIENTATION_UNDEFINED &&
            newConfig.orientation != lastOrientation
        lastOrientation = newConfig.orientation
        lastWidthDp = newConfig.screenWidthDp
        lastHeightDp = newConfig.screenHeightDp
        if (orientationChanged) {
            configureTransparentWindow()
            val prompt = Dialog.pendingPrompt ?: return
            val host = promptContainer ?: return
            renderPromptInto(host, prompt, forceRedraw = true, ignoreSpan = true)
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        val card = activeCard
        val host = promptContainer
        if (card != null && host != null && host.visibility == View.VISIBLE && card.width > 0 && card.height > 0) {
            val loc = IntArray(2)
            card.getLocationInWindow(loc)
            val totalH = window?.window?.decorView?.height?.takeIf { it > 0 } ?: host.height
            val hostW = host.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val isFloating = renderedPrompt?.isFloating == true
            val isNarrowPane = !isFloating && card.width < (hostW * 0.90f)
            if (isFloating) {
                // Report full window height so the host floating app does not resize or pan.
                outInsets.contentTopInsets = totalH
                outInsets.visibleTopInsets = totalH
            } else if (isNarrowPane) {
                // Push the fullscreen chat input box above our sheet (contentTopInsets = loc[1])
                // while keeping visibleTopInsets = totalH so SystemUI does not paint an extra slab.
                outInsets.contentTopInsets = loc[1]
                outInsets.visibleTopInsets = totalH
            } else {
                outInsets.contentTopInsets = loc[1]
                outInsets.visibleTopInsets = loc[1]
            }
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
                    @Suppress("DEPRECATION")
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
            renderedPrompt = null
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
                w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                w.setDimAmount(0f)
                w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                @Suppress("DEPRECATION")
                w.statusBarColor = Color.TRANSPARENT
                @Suppress("DEPRECATION")
                w.navigationBarColor = Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    @Suppress("DEPRECATION")
                    w.navigationBarDividerColor = Color.TRANSPARENT
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    w.isNavigationBarContrastEnforced = false
                    @Suppress("DEPRECATION")
                    w.isStatusBarContrastEnforced = false
                }
                WindowCompat.setDecorFitsSystemWindows(w, false)
                if (Dialog.pendingPrompt?.isFloating == true) {
                    // Expand SoftInputWindow to full screen (Gboard floating style) so the card
                    // can render directly above the floating app's composer instead of bottom-docked.
                    w.setWindowAnimations(0)
                    w.setLayout(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT
                    )
                    w.setGravity(Gravity.TOP or Gravity.START)
                } else {
                    w.setLayout(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.WRAP_CONTENT
                    )
                    w.setGravity(Gravity.BOTTOM)
                }
                clearSystemBackgrounds(w.decorView, promptContainer)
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

    /** Recursively clears opaque system/OEM IME chrome backgrounds while keeping the prompt card intact. */
    private fun clearSystemBackgrounds(view: View, stopAt: View?) {
        if (view === stopAt) return
        view.background = null
        view.setBackgroundColor(Color.TRANSPARENT)
        PromptStyle.disableForceDarkIfSupported(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                clearSystemBackgrounds(view.getChildAt(i), stopAt)
            }
        }
    }

    private fun renderPromptInto(
        host: FrameLayout,
        prompt: Dialog.PendingPrompt?,
        forceRedraw: Boolean = false,
        ignoreSpan: Boolean = false
    ) {
        val cfg = resources.configuration
        lastOrientation = cfg.orientation
        lastWidthDp = cfg.screenWidthDp
        lastHeightDp = cfg.screenHeightDp
        if (prompt == null) {
            activeCard = null
            renderedPrompt = null
            lastRenderedWidthPx = 0
            host.removeAllViews()
            host.setOnApplyWindowInsetsListener(null)
            host.visibility = View.GONE
            return
        }
        if (!forceRedraw && renderedPrompt === prompt && activeCard != null) {
            return
        }
        activeCard = null
        renderedPrompt = null
        host.removeAllViews()
        host.setOnApplyWindowInsetsListener(null)
        val targetH = if (prompt.isFloating) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        host.layoutParams = (host.layoutParams ?: ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, targetH)).apply {
            width = ViewGroup.LayoutParams.MATCH_PARENT
            height = targetH
        }
        host.visibility = View.VISIBLE
        val card = Dialog.buildPanel(this, host, prompt, ignoreSpan = ignoreSpan) { choice ->
            activeCard = null
            renderedPrompt = null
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
        renderedPrompt = prompt
        lastRenderedWidthPx = host.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        host.post { configureTransparentWindow() }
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
