package com.anonymousx97.ophis.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptStyleTest {

    @Test
    fun orderButtonsTopDown_putsRejectInsertSend() {
        val input = listOf(
            PromptStyle.BtnSpec(id = "allow", label = "Send", primary = true),
            PromptStyle.BtnSpec(id = "insert", label = "Insert", primary = false),
            PromptStyle.BtnSpec(id = "reject", label = "Reject", primary = false)
        )
        val ordered = PromptStyle.orderButtonsTopDown(input).map { it.id }
        assertEquals(listOf("reject", "insert", "allow"), ordered)
    }

    @Test
    fun computeAnchorSpan_fitsRightPaneInputExactlyOnTablet() {
        val anchor = SnapshotBounds(left = 540, top = 900, right = 1240, bottom = 960)
        val span = PromptStyle.computeAnchorSpan(
            anchor = anchor,
            windowLeftPx = 0,
            windowWidthPx = 1280,
            sideMarginPx = 6,
            minWidthPx = 220,
            fallbackMaxWidthPx = 420
        )
        assertEquals(540, span.left)
        assertEquals(700, span.width)
    }

    @Test
    fun computeAnchorSpan_appliesWindowOffsetForSplitScreen() {
        val anchor = SnapshotBounds(left = 700, top = 900, right = 1100, bottom = 960)
        val span = PromptStyle.computeAnchorSpan(
            anchor = anchor,
            windowLeftPx = 400,
            windowWidthPx = 800,
            sideMarginPx = 6,
            minWidthPx = 220,
            fallbackMaxWidthPx = 420
        )
        assertEquals(300, span.left)
        assertEquals(400, span.width)
    }

    @Test
    fun computeAnchorSpan_enforcesMinWidthAndClampsEdges() {
        val narrowRight = SnapshotBounds(left = 950, top = 900, right = 1000, bottom = 960)
        val span = PromptStyle.computeAnchorSpan(
            anchor = narrowRight,
            windowLeftPx = 0,
            windowWidthPx = 1000,
            sideMarginPx = 10,
            minWidthPx = 220,
            fallbackMaxWidthPx = 420
        )
        assertEquals(220, span.width)
        assertEquals(770, span.left)
    }

    @Test
    fun computeAnchorSpan_centersBoundedFallbackWhenUnanchored() {
        val span = PromptStyle.computeAnchorSpan(
            anchor = null,
            windowLeftPx = 0,
            windowWidthPx = 1024,
            sideMarginPx = 6,
            minWidthPx = 220,
            fallbackMaxWidthPx = 420
        )
        assertEquals(420, span.width)
        assertEquals(302, span.left)
    }

    @Test
    fun findInputAnchorInSnapshot_prefersFocusedNonPasswordEditable() {
        val entries = listOf(
            entry(bounds = SnapshotBounds(0, 100, 500, 160), editable = true, focused = false),
            entry(bounds = SnapshotBounds(0, 200, 500, 260), editable = true, focused = true, password = true),
            entry(bounds = SnapshotBounds(320, 800, 960, 860), editable = true, focused = true)
        )
        assertEquals(SnapshotBounds(320, 800, 960, 860), PromptStyle.findInputAnchorInSnapshot(entries))
    }

    @Test
    fun findInputAnchorInSnapshot_fallsBackToBottomMostEditableAndIgnoresPassword() {
        val entries = listOf(
            entry(bounds = SnapshotBounds(0, 100, 500, 160), editable = true, focused = false),
            entry(bounds = SnapshotBounds(320, 800, 960, 860), editable = true, focused = false),
            entry(bounds = SnapshotBounds(320, 900, 960, 960), editable = true, focused = true, password = true)
        )
        assertEquals(SnapshotBounds(320, 800, 960, 860), PromptStyle.findInputAnchorInSnapshot(entries))
        assertNull(PromptStyle.findInputAnchorInSnapshot(emptyList()))
    }

    @Test
    fun palettes_areStrictlyMonochrome() {
        listOf(false, true).forEach { dark ->
            val p = PromptStyle.palette(dark)
            val colors = listOf(
                p.cardBg, p.overlayCardBg, p.surface, p.surfaceVariant,
                p.outline, p.onSurface, p.onSurfaceVariant, p.secondary, p.primary, p.onPrimary
            )
            colors.forEach { argb ->
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val spread = maxOf(r, g, b) - minOf(r, g, b)
                assertTrue("Expected neutral gray/black/white, got 0x${argb.toUInt().toString(16)}", spread <= 8)
            }
        }
    }

    private fun entry(
        bounds: SnapshotBounds,
        editable: Boolean,
        focused: Boolean,
        password: Boolean = false
    ) = SnapshotEntry(
        ref = null,
        parentRef = null,
        depth = 1,
        viewId = null,
        className = "android.widget.EditText",
        packageName = "com.example",
        text = null,
        contentDesc = null,
        hintText = null,
        bounds = bounds,
        actions = emptyList(),
        isClickable = false,
        isLongClickable = false,
        isEditable = editable,
        isScrollable = false,
        isFocusable = true,
        isFocused = focused,
        isCheckable = false,
        isChecked = false,
        isSelected = false,
        isEnabled = true,
        isVisible = true,
        isPassword = password
    )
}
