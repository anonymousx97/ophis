package com.anonymousx97.ophis.service.ime

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.service.PromptCardBuilder
import com.anonymousx97.ophis.service.PromptStyle
import com.anonymousx97.ophis.service.ScreenBridge
import com.anonymousx97.ophis.service.SnapshotBounds
import com.anonymousx97.ophis.service.dp
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Monochrome SwiftSlate **Option 1 Full-Width Docked Sheet** confirmation panel rendered inside
 * [com.anonymousx97.ophis.service.MediaImeService]: edge-to-edge top-rounded sheet (`210dp`
 * Fill Box), optional dynamic `header`/`footer` pill rows, borderless tonal text box, and a
 * dedicated bottom safe band (`maxOf(navBottom, 36dp)`) for the gesture pill and `⌨` switcher.
 */
internal object Dialog {

    private const val DEFAULT_TIMEOUT_MS = 60_000L
    private const val MIN_TIMEOUT_MS = 1_000L
    private const val MAX_TIMEOUT_MS = 120_000L
    private const val HIDE_GRACE_MS = 450L

    data class PendingPrompt(
        val specJson: String,
        val previousImeId: String,
        val resolvedInputSpan: SnapshotBounds? = null,
        val createdAtMs: Long = SystemClock.elapsedRealtime(),
        val onChoice: (choice: String?) -> Unit
    ) {
        val completed = AtomicBoolean(false)
    }

    @Volatile
    var pendingPrompt: PendingPrompt? = null

    fun canCancelOnHide(prompt: PendingPrompt): Boolean =
        (SystemClock.elapsedRealtime() - prompt.createdAtMs) >= HIDE_GRACE_MS

    fun complete(prompt: PendingPrompt, choice: String?) {
        if (!prompt.completed.compareAndSet(false, true)) return
        if (pendingPrompt === prompt) pendingPrompt = null
        prompt.onChoice(choice)
    }

    /**
     * Attaches the full-width docked sheet + bottom safe band flush against the bottom edge of
     * [host] (zero outer left/right margins), scaled proportionally to `host.width`.
     */
    fun buildPanel(
        context: Context,
        host: FrameLayout,
        prompt: PendingPrompt,
        @Suppress("UNUSED_PARAMETER") ignoreSpan: Boolean = false,
        onChoice: (String?) -> Unit
    ): View? {
        val spec = PromptStyle.parseSpec(
            specJson = prompt.specJson,
            defaultTimeoutMs = DEFAULT_TIMEOUT_MS,
            minTimeoutMs = MIN_TIMEOUT_MS,
            maxTimeoutMs = MAX_TIMEOUT_MS,
            triggerPrefixes = CommandManager.peekCachedPrefixes()
        ) ?: return null

        val dm = context.resources.displayMetrics
        val hostW = host.width.takeIf { it > 0 } ?: dm.widthPixels
        val pal = PromptStyle.palette(context)
        val minNavBandPx = context.dp(PromptStyle.NAV_BAND_MIN_HEIGHT_DP)

        val built = PromptCardBuilder.build(
            context = context,
            spec = spec,
            overlayMode = false,
            allowInlineEdit = false,
            stackButtonsVertically = spec.buttons.size >= 3 && hostW < context.dp(PromptStyle.MIN_CHIP_ROW_WIDTH_DP),
            dockedSheetMode = true,
            drawableWidthPx = hostW,
            onChoice = { id -> onChoice(id) }
        )

        val sheetRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            PromptStyle.disableForceDarkIfSupported(this)
        }
        sheetRoot.addView(
            built.root,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val divider = View(context).apply {
            setBackgroundColor(pal.outline)
        }
        sheetRoot.addView(
            divider,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                PromptStyle.dpPx(context, 1.0f)
            )
        )
        val navBand = View(context).apply {
            setBackgroundColor(pal.sheetBg)
        }
        val navBandLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            minNavBandPx
        )
        sheetRoot.addView(navBand, navBandLp)

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        )
        host.addView(sheetRoot, lp)

        host.setOnApplyWindowInsetsListener { _, insets ->
            val navBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            val nextNavH = maxOf(navBottom, minNavBandPx)
            if (navBandLp.height != nextNavH) {
                navBandLp.height = nextNavH
                navBand.layoutParams = navBandLp
            }
            insets
        }
        host.post { host.requestApplyInsets() }
        return sheetRoot
    }

    /** Swaps to `MediaImeService` (API 30+) to show the full-width docked confirmation sheet. */
    fun showPrompt(
        service: AccessibilityService,
        @Suppress("UNUSED_PARAMETER") screenBridge: ScreenBridge?,
        handler: Handler,
        swapLock: Any,
        onActiveImeChanged: (String?) -> Unit,
        specJson: String,
        isPaused: () -> Boolean
    ): Pair<Boolean, String?> {
        if (isPaused()) return true to null
        if (Looper.myLooper() == Looper.getMainLooper()) return false to null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false to null
        if (!ImeCommon.isImeEnabled(service)) return false to null

        val spec = PromptStyle.parseSpec(
            specJson = specJson,
            defaultTimeoutMs = DEFAULT_TIMEOUT_MS,
            minTimeoutMs = MIN_TIMEOUT_MS,
            maxTimeoutMs = MAX_TIMEOUT_MS,
            triggerPrefixes = CommandManager.peekCachedPrefixes()
        ) ?: return false to null

        val resultRef = AtomicReference<String?>(null)
        val started = ImeCommon.runGuardedSwap(
            service = service,
            handler = handler,
            swapLock = swapLock,
            onActiveImeChanged = onActiveImeChanged,
            timeoutMs = spec.timeoutMs,
            tag = "dialog",
            onBeforeSwitch = { prev, latch ->
                pendingPrompt = PendingPrompt(
                    specJson = specJson,
                    previousImeId = prev,
                    resolvedInputSpan = null
                ) { choice ->
                    resultRef.compareAndSet(null, choice)
                    latch.countDown()
                }
            },
            onCleanup = { pendingPrompt = null }
        )
        return if (!started) false to null else true to if (isPaused()) null else resultRef.get()
    }
}
