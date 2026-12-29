package com.anonymousx97.ophis.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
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
    fun isFloatingWindow_distinguishesFullscreenSplitAndTrueFloating() {
        // Fullscreen normal and fullscreen with soft keyboard open -> NOT floating (use IME).
        assertEquals(false, PromptStyle.isFloatingWindow(SnapshotBounds(0, 0, 1200, 2000), 1200, 2000))
        assertEquals(false, PromptStyle.isFloatingWindow(SnapshotBounds(0, 48, 1200, 1050), 1200, 2000))
        // Side-by-side split-screen panes docked to left or right edge -> NOT floating (use IME).
        assertEquals(false, PromptStyle.isFloatingWindow(SnapshotBounds(0, 0, 600, 2000), 1200, 2000))
        assertEquals(false, PromptStyle.isFloatingWindow(SnapshotBounds(600, 0, 1200, 2000), 1200, 2000))
        // True detached freeform/floating windows -> floating (use PromptOverlay).
        assertEquals(true, PromptStyle.isFloatingWindow(SnapshotBounds(180, 100, 1020, 1450), 1200, 2000))
        assertEquals(true, PromptStyle.isFloatingWindow(SnapshotBounds(400, 180, 1200, 1500), 1200, 2000))
        assertEquals(false, PromptStyle.isFloatingWindow(null, 1200, 2000))
    }

    @Test
    fun shouldDismissOverlayOnWindowChange_handlesShadeAppsGraceAndIme() {
        // Within grace period -> hold.
        assertEquals(false, PromptStyle.shouldDismissOverlayOnWindowChange("com.whatsapp", "com.android.systemui", "com.ophis", "com.gboard", 200, 450))
        // Notification shade / recents -> dismiss.
        assertTrue(PromptStyle.shouldDismissOverlayOnWindowChange("com.whatsapp", "com.android.systemui", "com.ophis", "com.gboard", 600, 450))
        // Different app / launcher -> dismiss.
        assertTrue(PromptStyle.shouldDismissOverlayOnWindowChange("com.whatsapp", "com.google.android.apps.nexuslauncher", "com.ophis", "com.gboard", 600, 450))
        // Same app, own package, or cached IME -> hold.
        assertEquals(false, PromptStyle.shouldDismissOverlayOnWindowChange("com.whatsapp", "com.whatsapp", "com.ophis", "com.gboard", 600, 450))
        assertEquals(false, PromptStyle.shouldDismissOverlayOnWindowChange("com.whatsapp", "com.ophis", "com.ophis", "com.gboard", 600, 450))
        assertEquals(false, PromptStyle.shouldDismissOverlayOnWindowChange("com.whatsapp", "com.gboard", "com.ophis", "com.gboard", 600, 450))
    }

    @Test
    fun didWindowBoundsChangeSignificantly_ignoresBottomKeyboardChangeDetectsMoveOrWidthResize() {
        val base = SnapshotBounds(100, 150, 900, 1400)
        // Small jitter -> ignored.
        assertEquals(false, PromptStyle.didWindowBoundsChangeSignificantly(base, SnapshotBounds(108, 155, 905, 1404), thresholdPx = 40))
        // Keyboard open/close shrinking only bottom -> ignored (re-anchor instead of auto-closing!).
        assertEquals(false, PromptStyle.didWindowBoundsChangeSignificantly(base, SnapshotBounds(100, 150, 900, 900), thresholdPx = 40))
        // Horizontal drag / top move / width resize -> dismiss.
        assertTrue(PromptStyle.didWindowBoundsChangeSignificantly(base, SnapshotBounds(160, 150, 960, 1400), thresholdPx = 40))
        assertTrue(PromptStyle.didWindowBoundsChangeSignificantly(base, SnapshotBounds(100, 260, 900, 1400), thresholdPx = 40))
        assertTrue(PromptStyle.didWindowBoundsChangeSignificantly(base, SnapshotBounds(100, 150, 760, 1400), thresholdPx = 40))
    }

    @Test
    fun expandComposerRowWithSiblings_matchesRealWhatsAppFullscreenAndFloatingDumps() {
        // Mirrors dumps/whatsapp-dm-with-reply.jsonl (flattened siblings under coordinator [0,190,1600,1707]).
        val fullWin = SnapshotBounds(0, 190, 1600, 1707)
        val fullNodes = listOf(
            entry(ref = 10, parentRef = null, bounds = fullWin, editable = false, focused = false),
            entry(ref = 63, parentRef = 10, bounds = SnapshotBounds(16, 1602, 112, 1698), editable = false, focused = false),
            entry(ref = 64, parentRef = 10, bounds = SnapshotBounds(112, 1621, 1373, 1679), editable = true, focused = true),
            entry(ref = 65, parentRef = 10, bounds = SnapshotBounds(1373, 1602, 1469, 1698), editable = false, focused = false),
            entry(ref = 66, parentRef = 10, bounds = SnapshotBounds(1485, 1600, 1581, 1696), editable = false, focused = false)
        )
        assertEquals(
            SnapshotBounds(16, 1600, 1581, 1698),
            PromptStyle.findInputAnchorInSnapshot(fullNodes, windowBounds = fullWin, maxRowHeightPx = 180)
        )

        // Mirrors dumps/whatsapp-dm-floating-with-reply.jsonl (floating window [1643,350,2434,908]).
        val floatWin = SnapshotBounds(1643, 350, 2434, 908)
        val floatNodes = listOf(
            entry(ref = 10, parentRef = null, bounds = floatWin, editable = false, focused = false),
            entry(ref = 31, parentRef = 10, bounds = SnapshotBounds(1659, 803, 1755, 899), editable = false, focused = false),
            entry(ref = 32, parentRef = 10, bounds = SnapshotBounds(1755, 822, 2207, 880), editable = true, focused = true),
            entry(ref = 33, parentRef = 10, bounds = SnapshotBounds(2207, 803, 2303, 899), editable = false, focused = false),
            entry(ref = 34, parentRef = 10, bounds = SnapshotBounds(2319, 801, 2415, 897), editable = false, focused = false)
        )
        assertEquals(
            SnapshotBounds(1659, 801, 2415, 899),
            PromptStyle.findInputAnchorInSnapshot(floatNodes, windowBounds = floatWin, maxRowHeightPx = 180)
        )
    }

    @Test
    fun shouldExpandComposerParent_widensInsideShortFloatingWindow() {
        val shortWin = SnapshotBounds(180, 100, 1020, 700) // 600px tall during open keyboard
        val entry = SnapshotBounds(320, 560, 720, 640)
        val composerRow = SnapshotBounds(190, 510, 1010, 690) // 180px = 30% of shortWin
        assertTrue(PromptStyle.shouldExpandComposerParent(entry, composerRow, shortWin, maxRowHeightPx = 200))
    }

    @Test
    fun shouldExpandComposerParent_widensRowAndStopsBeforeChatList() {
        val win = SnapshotBounds(0, 0, 1200, 2000)
        val entry = SnapshotBounds(140, 1800, 760, 1890)
        val pill = SnapshotBounds(32, 1790, 1040, 1900)
        val composerRow = SnapshotBounds(0, 1782, 1200, 1910)
        val chatRoot = SnapshotBounds(0, 0, 1200, 2000)

        assertTrue(PromptStyle.shouldExpandComposerParent(entry, pill, win, maxRowHeightPx = 192))
        assertTrue(PromptStyle.shouldExpandComposerParent(entry, composerRow, win, maxRowHeightPx = 192))
        assertEquals(false, PromptStyle.shouldExpandComposerParent(entry, chatRoot, win, maxRowHeightPx = 192))
    }

    @Test
    fun findInputAnchorInSnapshot_expandsFocusedEntryToComposerBar() {
        val win = SnapshotBounds(0, 0, 1200, 2000)
        val entries = listOf(
            entry(ref = 1, parentRef = null, bounds = SnapshotBounds(0, 0, 1200, 2000), editable = false, focused = false),
            entry(ref = 2, parentRef = 1, bounds = SnapshotBounds(12, 1782, 1188, 1910), editable = false, focused = false),
            entry(ref = 3, parentRef = 2, bounds = SnapshotBounds(24, 1790, 1040, 1900), editable = false, focused = false),
            entry(ref = 4, parentRef = 3, bounds = SnapshotBounds(140, 1800, 760, 1890), editable = true, focused = true)
        )
        assertEquals(
            SnapshotBounds(12, 1782, 1188, 1910),
            PromptStyle.findInputAnchorInSnapshot(entries, windowBounds = win, maxRowHeightPx = 192)
        )
    }

    @Test
    fun computeFloatingCardY_snapsFlushAboveInputBar() {
        val anchor = SnapshotBounds(200, 1180, 900, 1250)
        // Snaps flush onto anchor.top with 0px gap.
        assertEquals(
            680,
            PromptStyle.computeFloatingCardY(anchor, cardHeightPx = 500, safeTopPx = 120, safeBottomPx = 1280, gapPx = 0)
        )
        // Uses screen safeTop rather than clipping below input bar when space above is tight.
        assertEquals(
            120,
            PromptStyle.computeFloatingCardY(anchor, cardHeightPx = 1100, safeTopPx = 120, safeBottomPx = 1250, gapPx = 0)
        )
    }

    @Test
    fun parseRawDumpEntries_parsesCompactDumpAndResolvesComposerBar() {
        val specJson = """
            {
              "title": ".py",
              "body": "1",
              "dump": [
                {"ref":10,"d":1,"p":null,"b":[0,190,1600,1707],"f":[]},
                {"ref":63,"d":2,"p":10,"b":[16,1602,112,1698],"f":["click"]},
                {"ref":64,"d":2,"p":10,"b":[112,1621,1373,1679],"f":["edit","focused"]},
                {"ref":65,"d":2,"p":10,"b":[1373,1602,1469,1698],"f":["click"]},
                {"ref":66,"d":2,"p":10,"b":[1485,1600,1581,1696],"f":["click"]}
              ]
            }
        """.trimIndent()
        val entries = PromptStyle.parseRawDumpEntries(specJson)
        assertEquals(5, entries?.size)
        assertEquals(
            SnapshotBounds(16, 1600, 1581, 1698),
            PromptStyle.findInputAnchorInSnapshot(entries, windowBounds = SnapshotBounds(0, 190, 1600, 1707), maxRowHeightPx = 180)
        )
    }

    @Test
    fun computeVisualScale_clampsPhoneAndTabletBounds() {
        assertEquals(1.0f, PromptStyle.computeVisualScale(360f), 0.0001f)
        assertEquals(1.0f, PromptStyle.computeVisualScale(420f), 0.0001f)
        assertEquals(1.125f, PromptStyle.computeVisualScale(660f), 0.0001f)
        assertEquals(1.25f, PromptStyle.computeVisualScale(900f), 0.0001f)
        assertEquals(1.25f, PromptStyle.computeVisualScale(1280f), 0.0001f)
    }

    @Test
    fun stripTriggerPrefix_removesConfiguredPrefixLongestFirst() {
        assertEquals("py", PromptStyle.stripTriggerPrefix(".py", listOf(".")))
        assertEquals("ai", PromptStyle.stripTriggerPrefix("!ai", listOf(".", "!")))
        assertEquals("run", PromptStyle.stripTriggerPrefix("..run", listOf(".", "..")))
        assertEquals(".", PromptStyle.stripTriggerPrefix(".", listOf(".")))
        assertEquals("py", PromptStyle.stripTriggerPrefix("py", listOf(".")))
    }

    @Test
    fun parseSpec_supportsDynamicHeaderFooterAndOptionalIcons() {
        val defaultJson = """{"title":".py","subtitle":"Alex","body":"1"}"""
        val defSpec = PromptStyle.parseSpec(defaultJson, 60_000L, 1_000L, 120_000L, listOf("."))!!
        assertNull(defSpec.header)
        assertEquals(PromptStyle.MetaSlot(icon = "app", text = "py", label = "Alex"), defSpec.footer)

        val customJson = """
            {
              "title": "!ai",
              "subtitle": "Chat",
              "body": "hi",
              "header": {"text": "Top", "label": "App"},
              "footer": null
            }
        """.trimIndent()
        val customSpec = PromptStyle.parseSpec(customJson, 60_000L, 1_000L, 120_000L, listOf("!"))!!
        assertEquals(PromptStyle.MetaSlot(icon = null, text = "Top", label = "App"), customSpec.header)
        assertNull(customSpec.footer)

        val hiddenJson = """{"title":".py","body":"hi","header":null,"footer":{"icon":null,"text":"py"}}"""
        val hiddenSpec = PromptStyle.parseSpec(hiddenJson, 60_000L, 1_000L, 120_000L, listOf("."))!!
        assertNull(hiddenSpec.header)
        assertEquals(PromptStyle.MetaSlot(icon = null, text = "py", label = null), hiddenSpec.footer)
    }

    @Test
    fun expandComposerRowWithSiblings_ignoresLeftPaneOnTwoPaneTablet() {
        val tabletWin = SnapshotBounds(0, 0, 2560, 1600)
        val nodes = listOf(
            entry(ref = 1, parentRef = null, bounds = tabletWin, editable = false, focused = false),
            // Left pane row overlapping composer midY (different parentRef and far gap).
            entry(ref = 2, parentRef = 1, bounds = SnapshotBounds(0, 1480, 780, 1580), editable = false, focused = false),
            // Right pane composer container + flattened siblings (same parentRef = 10).
            entry(ref = 10, parentRef = 1, bounds = SnapshotBounds(900, 190, 2560, 1590), editable = false, focused = false),
            entry(ref = 11, parentRef = 10, bounds = SnapshotBounds(916, 1482, 1012, 1578), editable = false, focused = false),
            entry(ref = 12, parentRef = 10, bounds = SnapshotBounds(1012, 1501, 2333, 1559), editable = true, focused = true),
            entry(ref = 13, parentRef = 10, bounds = SnapshotBounds(2333, 1482, 2429, 1578), editable = false, focused = false),
            entry(ref = 14, parentRef = 10, bounds = SnapshotBounds(2445, 1480, 2541, 1576), editable = false, focused = false)
        )
        assertEquals(
            SnapshotBounds(916, 1480, 2541, 1578),
            PromptStyle.findInputAnchorInSnapshot(nodes, windowBounds = tabletWin, maxRowHeightPx = 180, maxGapPx = 48)
        )

        // Even with flat null parentRef, gap guard stops before left pane.
        val flatNodes = listOf(
            entry(ref = 2, parentRef = null, bounds = SnapshotBounds(0, 1480, 780, 1580), editable = false, focused = false),
            entry(ref = 11, parentRef = null, bounds = SnapshotBounds(916, 1482, 1012, 1578), editable = false, focused = false),
            entry(ref = 12, parentRef = null, bounds = SnapshotBounds(1012, 1501, 2333, 1559), editable = true, focused = true),
            entry(ref = 14, parentRef = null, bounds = SnapshotBounds(2445, 1480, 2541, 1576), editable = false, focused = false)
        )
        assertEquals(
            SnapshotBounds(916, 1482, 2333, 1578),
            PromptStyle.findInputAnchorInSnapshot(flatNodes, windowBounds = tabletWin, maxRowHeightPx = 180, maxGapPx = 48)
        )
    }

    @Test
    fun snapSpanIfNearFullWidth_snapsSinglePaneAndPreservesTwoPane() {
        assertEquals(
            PromptStyle.AnchorSpan(left = 0, width = 1600),
            PromptStyle.snapSpanIfNearFullWidth(PromptStyle.AnchorSpan(left = 16, width = 1565), 1600)
        )
        assertEquals(
            PromptStyle.AnchorSpan(left = 916, width = 1625),
            PromptStyle.snapSpanIfNearFullWidth(PromptStyle.AnchorSpan(left = 916, width = 1625), 2560)
        )
    }

    @Test
    fun parseSpec_parsesViaMode() {
        assertEquals("auto", PromptStyle.parseSpec("""{"title":".py","body":"1"}""", 60_000L, 1_000L, 120_000L)!!.via)
        assertEquals("ime", PromptStyle.parseSpec("""{"title":".py","body":"1","via":"ime"}""", 60_000L, 1_000L, 120_000L)!!.via)
        assertEquals("overlay", PromptStyle.parseSpec("""{"title":".py","body":"1","via":"OVERLAY"}""", 60_000L, 1_000L, 120_000L)!!.via)
        assertEquals("auto", PromptStyle.parseSpec("""{"title":".py","body":"1","via":"bogus"}""", 60_000L, 1_000L, 120_000L)!!.via)
    }

    @Test
    fun palettes_areStrictlyMonochrome() {
        listOf(false, true).forEach { dark ->
            val p = PromptStyle.palette(dark)
            val colors = listOf(
                p.sheetBg, p.cardBg, p.overlayCardBg, p.headerBg, p.surface, p.surfaceVariant,
                p.rejectBg, p.outline, p.insertOutline, p.onSurface, p.onSurfaceVariant,
                p.secondary, p.primary, p.onPrimary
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
        password: Boolean = false,
        ref: Int? = null,
        parentRef: Int? = null
    ) = SnapshotEntry(
        ref = ref,
        parentRef = parentRef,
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
