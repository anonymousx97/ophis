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
import com.anonymousx97.ophis.service.ScreenBridge
import com.anonymousx97.ophis.service.SnapshotBounds
import com.anonymousx97.ophis.service.assistant.PromptAnchorResolver
import com.anonymousx97.ophis.service.dp
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Monochrome SwiftSlate **Unified Box** confirmation panel rendered inside
 * [com.anonymousx97.ophis.service.MediaImeService].
 *
 * Accepts strictly form data (`specJson`, plus optional raw `"dump"` entries) — never external
 * bounds. Before showing, Kotlin parses the raw dump (or captures a live RAM snapshot via
 * [ScreenBridge] if missing) and snaps the card directly to the app's composer-bar span, `5dp`
 * above the nav / IME-chevron bar.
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
     * Attaches the unified-box card into [host], snapped to the Kotlin-resolved composer-bar
     * span (or centered `host.width - 2 * SIDE_MARGIN_DP` when unanchored or after rotation),
     * sitting `5dp` above the navigation / IME-chevron bar.
     */
    @SuppressLint("RtlHardcoded")
    fun buildPanel(
        context: Context,
        host: FrameLayout,
        prompt: PendingPrompt,
        ignoreSpan: Boolean = false,
        onChoice: (String?) -> Unit
    ): View? {
        val spec = PromptStyle.parseSpec(
            specJson = prompt.specJson,
            defaultTimeoutMs = DEFAULT_TIMEOUT_MS,
            minTimeoutMs = MIN_TIMEOUT_MS,
            maxTimeoutMs = MAX_TIMEOUT_MS
        ) ?: return null

        val dm0 = context.resources.displayMetrics
        val hostW0 = host.width.takeIf { it > 0 } ?: dm0.widthPixels
        val sideMargin0 = context.dp(PromptStyle.SIDE_MARGIN_DP)
        val estSpan = if (ignoreSpan) null else prompt.resolvedInputSpan?.takeIf {
            it.right > it.left && it.left >= -8 && it.right <= dm0.widthPixels + 8
        }
        val cardW = estSpan?.let { it.right - it.left } ?: (hostW0 - sideMargin0 * 2)
        val built = PromptCardBuilder.build(
            context = context,
            spec = spec,
            overlayMode = false,
            allowInlineEdit = false,
            stackButtonsVertically = spec.buttons.size >= 3 && cardW < context.dp(PromptStyle.MIN_CHIP_ROW_WIDTH_DP),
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
            val sideMargin = context.dp(PromptStyle.SIDE_MARGIN_DP)
            val maxW = (hostW - sideMargin * 2).coerceAtLeast(1)
            val validSpan = if (ignoreSpan) null else prompt.resolvedInputSpan?.takeIf {
                it.right > it.left && it.left >= -8 && it.right <= dm.widthPixels + 8
            }
            val cardLeft: Int
            val cardWidth: Int
            if (validSpan != null) {
                val span = PromptStyle.computeAnchorSpan(
                    anchor = validSpan,
                    windowLeftPx = hostLoc[0],
                    windowWidthPx = hostW,
                    sideMarginPx = sideMargin,
                    minWidthPx = context.dp(PromptStyle.MIN_CARD_WIDTH_DP),
                    fallbackMaxWidthPx = maxW
                )
                cardLeft = span.left
                cardWidth = span.width
            } else {
                cardLeft = sideMargin
                cardWidth = maxW
            }
            val bottomMargin = lastNavBottom + context.dp(PromptStyle.NAV_CLEARANCE_DP)
            if (lp.width != cardWidth || lp.leftMargin != cardLeft || lp.bottomMargin != bottomMargin) {
                lp.width = cardWidth
                lp.leftMargin = cardLeft
                lp.bottomMargin = bottomMargin
                card.layoutParams = lp
            }
        }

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
        host.post {
            host.requestApplyInsets()
            applyGeometry()
        }
        return card
    }

    /**
     * Resolves the current app's composer bar in Kotlin (from raw `"dump"` inside [specJson] if
     * present, else live [screenBridge] snapshot), then swaps to `MediaImeService` (API 30+).
     * Accepts form data only — never bounds.
     */
    fun showPrompt(
        service: AccessibilityService,
        screenBridge: ScreenBridge?,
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
            maxTimeoutMs = MAX_TIMEOUT_MS
        ) ?: return false to null

        // Resolve composer-bar span strictly in Kotlin before switching IME.
        val resolvedSpan = if (screenBridge != null) {
            PromptAnchorResolver.resolveInputSpanFromSpecOrDump(service, screenBridge, specJson)
        } else {
            val entries = PromptStyle.parseRawDumpEntries(specJson)
            PromptStyle.findInputAnchorInSnapshot(entries, windowBounds = null, maxRowHeightPx = service.dp(PromptStyle.MAX_COMPOSER_ROW_HEIGHT_DP))
        }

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
                    resolvedInputSpan = resolvedSpan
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
