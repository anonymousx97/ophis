package com.anonymousx97.ophis.service.ime

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import com.anonymousx97.ophis.service.PromptCardBuilder
import com.anonymousx97.ophis.service.PromptStyle
import com.anonymousx97.ophis.service.SnapshotBounds
import com.anonymousx97.ophis.service.dp
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Monochrome SwiftSlate **Unified Box** confirmation panel shown inside
 * [com.anonymousx97.ophis.service.MediaImeService], fitted directly to the target input box
 * and sitting `5dp` above the nav / IME-chevron bar.
 *
 * All colors, button ordering (`Reject -> Insert -> Send`), and anchor math come from
 * [PromptStyle] and [PromptCardBuilder] so IME and fallback overlay match exactly.
 */
internal object Dialog {

    private const val DEFAULT_TIMEOUT_MS = 60_000L
    private const val MIN_TIMEOUT_MS = 1_000L
    private const val MAX_TIMEOUT_MS = 120_000L
    private const val HIDE_GRACE_MS = 450L

    data class PendingPrompt(
        val specJson: String,
        val previousImeId: String,
        val anchor: SnapshotBounds? = null,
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
     * Attaches the unified-box card directly into [host], sized and left-aligned to
     * [prompt.anchor] (or centered bounded width when unanchored), `5dp` above the nav bar.
     * Returns the card [View] so [com.anonymousx97.ophis.service.MediaImeService.onComputeInsets]
     * can expose exact touch pass-through around the card on tablets.
     */
    @SuppressLint("RtlHardcoded")
    fun buildPanel(
        context: Context,
        host: FrameLayout,
        prompt: PendingPrompt,
        ignoreAnchor: Boolean = false,
        onChoice: (String?) -> Unit
    ): View? {
        val spec = PromptStyle.parseSpec(
            specJson = prompt.specJson,
            defaultTimeoutMs = DEFAULT_TIMEOUT_MS,
            minTimeoutMs = MIN_TIMEOUT_MS,
            maxTimeoutMs = MAX_TIMEOUT_MS
        ) ?: return null

        val built = PromptCardBuilder.build(
            context = context,
            spec = spec,
            overlayMode = false,
            allowInlineEdit = false,
            onChoice = { id -> onChoice(id) }
        )
        val card = built.root
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.LEFT
        )

        var lastNavBottom = 0

        fun applyGeometry() {
            val dm = context.resources.displayMetrics
            val hostW = host.width.takeIf { it > 0 } ?: dm.widthPixels
            val hostLoc = IntArray(2)
            host.getLocationOnScreen(hostLoc)
            val validAnchor = if (ignoreAnchor) null else prompt.anchor?.takeIf {
                it.left >= -8 && it.right <= dm.widthPixels + 8 && it.bottom <= dm.heightPixels + 8
            }
            val span = PromptStyle.computeAnchorSpan(
                anchor = validAnchor,
                windowLeftPx = hostLoc[0],
                windowWidthPx = hostW,
                sideMarginPx = context.dp(PromptStyle.SIDE_MARGIN_DP),
                minWidthPx = context.dp(PromptStyle.MIN_CARD_WIDTH_DP),
                fallbackMaxWidthPx = context.dp(PromptStyle.FALLBACK_MAX_WIDTH_DP)
            )
            val bottomMargin = lastNavBottom + context.dp(PromptStyle.NAV_CLEARANCE_DP)
            if (lp.width != span.width || lp.leftMargin != span.left || lp.bottomMargin != bottomMargin) {
                lp.width = span.width
                lp.leftMargin = span.left
                lp.bottomMargin = bottomMargin
                card.layoutParams = lp
            }
        }

        // Apply initial size immediately before first draw so width never flashes full-screen.
        applyGeometry()
        host.addView(card, lp)

        host.setOnApplyWindowInsetsListener { _, insets ->
            lastNavBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            applyGeometry()
            insets
        }
        host.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if ((right - left) != (oldRight - oldLeft)) {
                applyGeometry()
            }
        }
        host.post {
            host.requestApplyInsets()
            applyGeometry()
        }
        return card
    }

    /**
     * Shows the docked Ophis confirmation panel inside `MediaImeService` (API 30+),
     * always reverting strictly back to the user's previous IME.
     * Returns `true to choice` if handled by IME, or `false to null` to fall back to overlay.
     */
    fun showPrompt(
        service: AccessibilityService,
        handler: Handler,
        swapLock: Any,
        onActiveImeChanged: (String?) -> Unit,
        specJson: String,
        anchor: SnapshotBounds?,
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
            maxTimeoutMs = MAX_TIMEOUT_MS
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
                    anchor = anchor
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
