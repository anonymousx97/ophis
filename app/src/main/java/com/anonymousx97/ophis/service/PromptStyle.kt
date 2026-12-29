package com.anonymousx97.ophis.service

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import org.json.JSONObject

/**
 * Shared monochrome SwiftSlate palette, spec parser, ergonomic button order,
 * input-anchor layout math, and snapshot focus-bounds lookup reused by both
 * [com.anonymousx97.ophis.service.ime.Dialog] and [PromptOverlay].
 *
 * Colors match `ui/theme/Theme.kt` and the approved HTML preview exactly (zero red/green).
 */
internal object PromptStyle {

    const val CARD_RADIUS_DP = 16
    const val BOX_RADIUS_DP = 10
    const val BTN_RADIUS_DP = 10
    const val CARD_PAD_H_DP = 16
    const val CARD_PAD_V_DP = 14
    const val SECTION_GAP_DP = 12
    const val HEAD_PAD_H_DP = 13
    const val HEAD_PAD_V_DP = 8
    const val QUOTE_PAD_H_DP = 13
    const val QUOTE_PAD_V_DP = 8
    const val QUOTE_BAR_W_DP = 2
    const val QUOTE_GAP_DP = 8
    const val BODY_PAD_H_DP = 13
    const val BODY_PAD_V_DP = 12
    const val MAX_BODY_HEIGHT_DP = 180
    const val BTN_HEIGHT_DP = 48
    const val BTN_GAP_DP = 8
    const val NAV_CLEARANCE_DP = 5
    const val SIDE_MARGIN_DP = 6
    const val MIN_CARD_WIDTH_DP = 220
    const val FALLBACK_MAX_WIDTH_DP = 420
    const val MAX_COMPOSER_ROW_HEIGHT_DP = 100
    const val MAX_COMPOSER_PARENT_HOPS = 4
    const val WINDOW_CHANGE_THRESHOLD_DP = 20
    private const val FULLSCREEN_WIDTH_RATIO = 0.90f
    const val MAX_BUTTONS = 3
    const val MAX_TITLE_CHARS = 100
    const val MAX_SUBTITLE_CHARS = 80
    const val MAX_DETAILS_CHARS = 180
    const val MAX_BODY_CHARS = 2000
    const val MAX_BUTTON_LABEL_CHARS = 24

    data class Palette(
        val cardBg: Int,
        val overlayCardBg: Int,
        val surface: Int,
        val surfaceVariant: Int,
        val outline: Int,
        val onSurface: Int,
        val onSurfaceVariant: Int,
        val secondary: Int,
        val primary: Int,
        val onPrimary: Int,
        val ripple: Int
    )

    data class BtnSpec(val id: String, val label: String, val primary: Boolean)

    data class PromptSpec(
        val title: String,
        val subtitle: String?,
        val details: String?,
        val body: String,
        val editable: Boolean,
        val cancelable: Boolean,
        val timeoutMs: Long,
        val buttons: List<BtnSpec>
    )

    data class AnchorSpan(val left: Int, val width: Int)

    /** Screen-space anchor context pairing the expanded input bar with its host app window. */
    data class PromptAnchor(
        val input: SnapshotBounds?,
        val window: SnapshotBounds?,
        val isFloating: Boolean,
        val targetPackage: String? = null
    )

    fun isDarkMode(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    fun palette(context: Context): Palette = palette(isDarkMode(context))

    fun palette(dark: Boolean): Palette = if (dark) {
        Palette(
            cardBg = 0xFF000000.toInt(),
            overlayCardBg = 0xEB0D0D0D.toInt(),
            surface = 0xFF0D0D0D.toInt(),
            surfaceVariant = 0xFF1A1A1A.toInt(),
            outline = 0xFF2A2A2E.toInt(),
            onSurface = 0xFFE0E2E6.toInt(),
            onSurfaceVariant = 0xFF8A8A90.toInt(),
            secondary = 0xFFB0B3B8.toInt(),
            primary = 0xFFE0E2E6.toInt(),
            onPrimary = 0xFF000000.toInt(),
            ripple = 0x24FFFFFF
        )
    } else {
        Palette(
            cardBg = 0xFFFCFCFC.toInt(),
            overlayCardBg = 0xF0FCFCFC.toInt(),
            surface = 0xFFF2F2F4.toInt(),
            surfaceVariant = 0xFFE8E8EA.toInt(),
            outline = 0xFFD5D5DA.toInt(),
            onSurface = 0xFF1A1A1E.toInt(),
            onSurfaceVariant = 0xFF6E6E73.toInt(),
            secondary = 0xFF4A4A4F.toInt(),
            primary = 0xFF1A1A1E.toInt(),
            onPrimary = 0xFFFCFCFC.toInt(),
            ripple = 0x1A000000
        )
    }

    fun parseSpec(
        specJson: String,
        defaultTimeoutMs: Long,
        minTimeoutMs: Long,
        maxTimeoutMs: Long
    ): PromptSpec? {
        val spec = try { JSONObject(specJson) } catch (_: Exception) { return null }
        val buttons = ArrayList<BtnSpec>()
        spec.optJSONArray("buttons")?.let { arr ->
            for (i in 0 until arr.length().coerceAtMost(MAX_BUTTONS)) {
                val b = arr.optJSONObject(i) ?: continue
                val id = b.optString("id", "").trim()
                val label = b.optString("label", "").trim().take(MAX_BUTTON_LABEL_CHARS)
                if (id.isNotEmpty() && label.isNotEmpty()) {
                    buttons.add(BtnSpec(id, label, b.optBoolean("primary", false)))
                }
            }
        }
        if (buttons.isEmpty()) buttons.add(BtnSpec("ok", "OK", true))
        return PromptSpec(
            title = spec.optString("title", "").take(MAX_TITLE_CHARS),
            subtitle = spec.optNonBlank("subtitle", MAX_SUBTITLE_CHARS),
            details = spec.optNonBlank("details", MAX_DETAILS_CHARS),
            body = spec.optString("body", "").take(MAX_BODY_CHARS),
            editable = spec.optBoolean("editable", false),
            cancelable = spec.optBoolean("cancelable", true),
            timeoutMs = spec.optLong("timeout_ms", defaultTimeoutMs).coerceIn(minTimeoutMs, maxTimeoutMs),
            buttons = buttons
        )
    }

    /**
     * Ergonomic thumb-zone vertical order: `Reject` (top) -> secondary actions (`Insert`) ->
     * `primary` (`Send`) at the bottom closest to the thumb / input bar.
     */
    fun orderButtonsTopDown(buttons: List<BtnSpec>): List<BtnSpec> {
        val rejects = buttons.filter { isRejectButton(it) }
        val primaries = buttons.filter { it.primary && !isRejectButton(it) }
        val middles = buttons.filter { !it.primary && !isRejectButton(it) }
        return rejects + middles + primaries
    }

    fun isRejectButton(btn: BtnSpec): Boolean =
        btn.id.equals("reject", ignoreCase = true) || btn.id.equals("cancel", ignoreCase = true)

    /**
     * Fits the card edge-to-edge to [anchor] in window-local coordinates (never center-aligning
     * an anchored card away from its input box). Falls back to a centered bounded width when
     * [anchor] is null or empty.
     */
    fun computeAnchorSpan(
        anchor: SnapshotBounds?,
        windowLeftPx: Int,
        windowWidthPx: Int,
        sideMarginPx: Int,
        minWidthPx: Int,
        fallbackMaxWidthPx: Int
    ): AnchorSpan {
        val safeWindowW = windowWidthPx.coerceAtLeast(1)
        val safeMargin = sideMarginPx.coerceAtLeast(0).coerceAtMost(safeWindowW / 4)
        val maxUsableW = (safeWindowW - safeMargin * 2).coerceAtLeast(1)
        val effMinW = minWidthPx.coerceIn(1, maxUsableW)

        if (anchor != null && anchor.right > anchor.left) {
            val rawLeft = anchor.left - windowLeftPx
            val rawWidth = anchor.right - anchor.left
            val width = rawWidth.coerceIn(effMinW, maxUsableW)
            val maxLeft = (safeWindowW - safeMargin - width).coerceAtLeast(safeMargin)
            val left = rawLeft.coerceIn(safeMargin, maxLeft)
            return AnchorSpan(left = left, width = width)
        }
        val width = fallbackMaxWidthPx.coerceIn(effMinW, maxUsableW)
        val left = ((safeWindowW - width) / 2).coerceAtLeast(safeMargin)
        return AnchorSpan(left = left, width = width)
    }

    /**
     * Returns `true` strictly for detached floating/freeform windows. Fullscreen apps (even when
     * the soft keyboard shrinks their height) and edge-docked split-screen panes return `false`
     * so they keep using the docked `MediaImeService`.
     */
    fun isFloatingWindow(windowBounds: SnapshotBounds?, screenW: Int, screenH: Int): Boolean {
        if (windowBounds == null || screenW <= 0 || screenH <= 0) return false
        val w = windowBounds.right - windowBounds.left
        val h = windowBounds.bottom - windowBounds.top
        if (w <= 0 || h <= 0) return false
        val edgePx = (screenW * 0.03f).toInt().coerceAtLeast(12)
        val topPx = (screenH * 0.06f).toInt().coerceAtLeast(24)
        val bottomPx = (screenH * 0.08f).toInt().coerceAtLeast(32)
        val horizFloating = windowBounds.left > edgePx && windowBounds.right < screenW - edgePx
        val vertFloating = w < screenW * FULLSCREEN_WIDTH_RATIO &&
            windowBounds.top > topPx && windowBounds.bottom < screenH - bottomPx
        return horizFloating || vertFloating
    }

    fun shouldDismissOverlayOnWindowChange(
        activePackage: String?,
        eventPackage: String?,
        ownPackage: String,
        cachedImePackage: String?,
        elapsedSinceShownMs: Long,
        graceMs: Long
    ): Boolean {
        if (elapsedSinceShownMs < graceMs) return false
        if (eventPackage.isNullOrBlank()) return false
        if (eventPackage == ownPackage) return false
        if (!cachedImePackage.isNullOrBlank() && eventPackage == cachedImePackage) return false
        if (eventPackage == "com.android.systemui") return true
        return !activePackage.isNullOrBlank() && eventPackage != activePackage
    }

    fun didWindowBoundsChangeSignificantly(
        oldBounds: SnapshotBounds?,
        newBounds: SnapshotBounds?,
        thresholdPx: Int
    ): Boolean {
        if (oldBounds == null || newBounds == null) return false
        return kotlin.math.abs(oldBounds.left - newBounds.left) > thresholdPx ||
            kotlin.math.abs(oldBounds.top - newBounds.top) > thresholdPx ||
            kotlin.math.abs(oldBounds.right - newBounds.right) > thresholdPx ||
            kotlin.math.abs(oldBounds.bottom - newBounds.bottom) > thresholdPx
    }

    /**
     * App-agnostic check for widening an inner `EditText` (like `entry`) up to its single-row
     * composer pill/bar while stopping before chat-list containers or window boundaries.
     */
    fun shouldExpandComposerParent(
        entryBounds: SnapshotBounds,
        parentBounds: SnapshotBounds,
        windowBounds: SnapshotBounds?,
        maxRowHeightPx: Int
    ): Boolean {
        val parentW = parentBounds.right - parentBounds.left
        val parentH = parentBounds.bottom - parentBounds.top
        val entryH = (entryBounds.bottom - entryBounds.top).coerceAtLeast(1)
        if (parentW <= 0 || parentH <= 0) return false
        if (parentBounds.left > entryBounds.left + 8 || parentBounds.right < entryBounds.right - 8) return false
        if (parentBounds.top > entryBounds.top + 8 || parentBounds.bottom < entryBounds.bottom - 8) return false
        val maxAllowedH = maxOf((entryH * 2.2f).toInt(), maxRowHeightPx)
        if (parentH > maxAllowedH) return false
        if (windowBounds != null && windowBounds.right > windowBounds.left && windowBounds.bottom > windowBounds.top) {
            val winH = windowBounds.bottom - windowBounds.top
            if (parentH >= winH * 0.55f) return false
            if (parentBounds.left < windowBounds.left - 8 || parentBounds.right > windowBounds.right + 8) return false
        }
        return true
    }

    /**
     * Finds the best visible non-password input box bounds from a RAM screen snapshot when direct
     * focus IPC returns nothing, then widens it to its enclosing single-row composer bar.
     * Never reads or logs node text.
     */
    fun findInputAnchorInSnapshot(
        entries: List<SnapshotEntry>?,
        windowBounds: SnapshotBounds? = null,
        maxRowHeightPx: Int = 0
    ): SnapshotBounds? {
        if (entries.isNullOrEmpty()) return null
        fun SnapshotEntry.usable(): Boolean =
            isVisible && !isPassword && bounds.right > bounds.left && bounds.bottom > bounds.top

        val chosen = entries.firstOrNull { it.usable() && it.isEditable && it.isFocused }
            ?: run {
                val editables = entries.filter { it.usable() && it.isEditable }
                when {
                    editables.isEmpty() -> return null
                    editables.size == 1 -> editables[0]
                    else -> editables.filter { it.isEnabled }.maxByOrNull { it.bounds.bottom }
                        ?: editables.maxByOrNull { it.bounds.bottom }
                }
            } ?: return null

        if (maxRowHeightPx <= 0) return chosen.bounds
        val byRef = entries.mapNotNull { e -> e.ref?.let { it to e } }.toMap()
        val entryBounds = chosen.bounds
        var best = entryBounds
        var current = chosen
        for (hop in 0 until MAX_COMPOSER_PARENT_HOPS) {
            val parent = current.parentRef?.let(byRef::get) ?: break
            if (shouldExpandComposerParent(entryBounds, parent.bounds, windowBounds, maxRowHeightPx)) {
                if ((parent.bounds.right - parent.bounds.left) >= (best.right - best.left)) {
                    best = parent.bounds
                }
                current = parent
            } else {
                break
            }
        }
        return best
    }

    fun computeFloatingCardY(
        anchor: SnapshotBounds?,
        cardHeightPx: Int,
        safeTopPx: Int,
        safeBottomPx: Int,
        gapPx: Int
    ): Int {
        val maxY = (safeBottomPx - cardHeightPx).coerceAtLeast(safeTopPx)
        val rawY = if (anchor != null && anchor.bottom > anchor.top) {
            when {
                anchor.top - gapPx - cardHeightPx >= safeTopPx -> anchor.top - gapPx - cardHeightPx
                anchor.bottom + gapPx + cardHeightPx <= safeBottomPx -> anchor.bottom + gapPx
                else -> maxY
            }
        } else {
            maxY
        }
        return rawY.coerceIn(safeTopPx, maxY)
    }

    fun roundedRect(fill: Int, radiusPx: Float, strokePx: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    fun disableForceDarkIfSupported(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            view.isForceDarkAllowed = false
        }
    }

    private fun JSONObject.optNonBlank(key: String, maxChars: Int): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").takeIf { it.isNotBlank() }?.take(maxChars)
    }
}
