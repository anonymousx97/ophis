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
     * Finds the best visible non-password input box bounds from a RAM screen snapshot when direct
     * focus IPC returns nothing. Never reads or logs node text.
     */
    fun findInputAnchorInSnapshot(entries: List<SnapshotEntry>?): SnapshotBounds? {
        if (entries.isNullOrEmpty()) return null
        fun SnapshotEntry.usable(): Boolean =
            isVisible && !isPassword && bounds.right > bounds.left && bounds.bottom > bounds.top

        entries.firstOrNull { it.usable() && it.isEditable && it.isFocused }?.let { return it.bounds }
        val editables = entries.filter { it.usable() && it.isEditable }
        if (editables.isEmpty()) return null
        if (editables.size == 1) return editables[0].bounds
        return editables.filter { it.isEnabled }.maxByOrNull { it.bounds.bottom }?.bounds
            ?: editables.maxByOrNull { it.bounds.bottom }?.bounds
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
