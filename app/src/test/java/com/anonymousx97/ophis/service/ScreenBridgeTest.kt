package com.anonymousx97.ophis.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenBridgeTest {

    private class FakeSnapshotNode(
        override val viewId: String? = null,
        override val className: String? = "android.view.View",
        override val packageName: String? = "com.example.chat",
        override val text: String? = null,
        override val contentDesc: String? = null,
        override val hintText: String? = null,
        override val bounds: SnapshotBounds = SnapshotBounds(0, 0, 100, 50),
        override val isClickable: Boolean = false,
        override val isLongClickable: Boolean = false,
        override val isEditable: Boolean = false,
        override val isScrollable: Boolean = false,
        override val isFocusable: Boolean = false,
        override val isFocused: Boolean = false,
        override val isCheckable: Boolean = false,
        override val isChecked: Boolean = false,
        override val isSelected: Boolean = false,
        override val isEnabled: Boolean = true,
        override val isVisible: Boolean = true,
        override var isPassword: Boolean = false,
        override val actions: List<Int> = emptyList(),
        private val children: List<FakeSnapshotNode> = emptyList(),
        private val refreshResult: Boolean = true,
        private val passwordOnRefresh: Boolean? = null,
        private val actionResult: Boolean = true
    ) : SnapshotNode {
        var recycled = false
        var recycleCount = 0
        var lastActionId: Int? = null
        var lastActionArgs: Map<String, Any?>? = null
        var actionCallCount = 0

        override val childCount: Int get() = children.size
        override fun getChild(index: Int): SnapshotNode? = children.getOrNull(index)

        override fun refresh(): Boolean {
            if (passwordOnRefresh != null) {
                isPassword = passwordOnRefresh
            }
            return refreshResult
        }

        override fun performAction(actionId: Int, args: Map<String, Any?>?): Boolean {
            actionCallCount++
            lastActionId = actionId
            lastActionArgs = args
            return actionResult
        }

        override fun recycle() {
            recycled = true
            recycleCount++
        }
    }

    @Test
    fun flatSnapshotDropsEmptyWrappersAndRecyclesThem() {
        val label = FakeSnapshotNode(viewId = "com.example.chat:id/title", text = "Alice")
        val emptyChild = FakeSnapshotNode(className = "android.widget.LinearLayout", children = listOf(label))
        val root = FakeSnapshotNode(className = "android.widget.FrameLayout", children = listOf(emptyChild))

        val bridge = ScreenBridge(
            rootProvider = { root },
            globalActionRunner = { false },
            isPaused = { false },
            packageAllowed = { true },
            activeWindowAllowed = { true }
        )
        val snap = bridge.snapshot(SnapshotOptions(raw = false, tree = false))!!

        assertEquals(1, snap.count)
        assertEquals(1, snap.nodes!!.size)
        assertEquals("Alice", snap.nodes!![0].text)
        assertTrue(root.recycled)
        assertTrue(emptyChild.recycled)
        assertFalse(label.recycled)
        assertEquals(1, bridge.retainedCount())
    }

    @Test
    fun rawSnapshotKeepsEmptyWrappers() {
        val label = FakeSnapshotNode(text = "Alice")
        val wrapper = FakeSnapshotNode(className = "android.widget.LinearLayout", children = listOf(label))
        val root = FakeSnapshotNode(className = "android.widget.FrameLayout", children = listOf(wrapper))

        val bridge = ScreenBridge(
            rootProvider = { root },
            globalActionRunner = { false },
            isPaused = { false },
            packageAllowed = { true },
            activeWindowAllowed = { true }
        )
        val snap = bridge.snapshot(SnapshotOptions(raw = true, tree = false))!!

        assertEquals(3, snap.count)
        assertEquals(3, bridge.retainedCount())
    }

    @Test
    fun treeSnapshotSplicesDroppedWrappersAndKeepsRoot() {
        val btn = FakeSnapshotNode(viewId = "com.example.chat:id/send", isClickable = true, actions = listOf(16))
        val wrapper = FakeSnapshotNode(className = "android.widget.LinearLayout", children = listOf(btn))
        val root = FakeSnapshotNode(className = "android.widget.FrameLayout", children = listOf(wrapper))

        val bridge = ScreenBridge(
            rootProvider = { root },
            globalActionRunner = { false },
            isPaused = { false },
            packageAllowed = { true },
            activeWindowAllowed = { true }
        )
        val snap = bridge.snapshot(SnapshotOptions(raw = false, tree = true))!!

        assertNull(snap.nodes)
        assertNotNull(snap.root)
        assertEquals(2, snap.count)
        assertEquals(1, snap.root!!.children.size)
        assertEquals("com.example.chat:id/send", snap.root!!.children[0].viewId)
        assertFalse(root.recycled)
        assertTrue(wrapper.recycled)
        assertFalse(btn.recycled)
    }

    @Test
    fun passwordNodeIsRedactedPrunedAndNotRetained() {
        val secretChild = FakeSnapshotNode(text = "hidden-child")
        val passwordNode = FakeSnapshotNode(
            viewId = "com.example.chat:id/pw",
            text = "super-secret",
            contentDesc = "super-secret",
            hintText = "secret-hint",
            isPassword = true,
            isEditable = true,
            actions = listOf(16, 16384),
            children = listOf(secretChild)
        )
        val root = FakeSnapshotNode(children = listOf(passwordNode))

        val bridge = ScreenBridge(
            rootProvider = { root },
            globalActionRunner = { false },
            isPaused = { false },
            packageAllowed = { true },
            activeWindowAllowed = { true }
        )
        val snap = bridge.snapshot(SnapshotOptions())!!

        assertEquals(1, snap.nodes!!.size)
        val entry = snap.nodes!![0]
        assertTrue(entry.isPassword)
        assertNull(entry.ref)
        assertEquals(ScreenBridge.REDACTED_TEXT, entry.text)
        assertEquals(ScreenBridge.REDACTED_TEXT, entry.contentDesc)
        assertNull(entry.hintText)
        assertTrue(entry.actions.isEmpty())
        assertTrue(passwordNode.recycled)
        assertFalse(secretChild.recycled) // never descended into password child
        assertEquals(0, bridge.retainedCount())
    }

    @Test
    fun newSnapshotAndClearRecyclePreviousNodes() {
        val firstNode = FakeSnapshotNode(text = "one")
        val secondNode = FakeSnapshotNode(text = "two")
        var current = firstNode

        val bridge = ScreenBridge(
            rootProvider = { current },
            globalActionRunner = { false },
            isPaused = { false },
            packageAllowed = { true },
            activeWindowAllowed = { true }
        )
        val snap1 = bridge.snapshot()!!
        val ref1 = snap1.nodes!![0].ref!!
        assertFalse(firstNode.recycled)

        current = secondNode
        bridge.snapshot()
        assertTrue(firstNode.recycled)
        assertFalse(secondNode.recycled)
        assertFalse(bridge.nodeAction(ref1, 16))

        bridge.clear()
        assertTrue(secondNode.recycled)
        assertEquals(0, bridge.retainedCount())
    }

    @Test
    fun nodeActionForwardsArgsAndGuardsRefreshAndPasswordToctou() {
        val normalNode = FakeSnapshotNode(text = "ok", isClickable = true)
        val flippedNode = FakeSnapshotNode(text = "now-pw", isEditable = true, passwordOnRefresh = true)
        val staleNode = FakeSnapshotNode(text = "gone", isClickable = true, refreshResult = false)
        val root = FakeSnapshotNode(children = listOf(normalNode, flippedNode, staleNode))

        val bridge = ScreenBridge(
            rootProvider = { root },
            globalActionRunner = { it == 1 },
            isPaused = { false },
            packageAllowed = { true },
            activeWindowAllowed = { true }
        )
        val snap = bridge.snapshot()!!
        val normalRef = snap.nodes!![0].ref!!
        val flippedRef = snap.nodes!![1].ref!!
        val staleRef = snap.nodes!![2].ref!!

        val args = mapOf("ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE" to "hello")
        assertTrue(bridge.nodeAction(normalRef, 2097152, args))
        assertEquals(2097152, normalNode.lastActionId)
        assertEquals(args, normalNode.lastActionArgs)

        assertFalse(bridge.nodeAction(flippedRef, 16))
        assertEquals(0, flippedNode.actionCallCount)

        assertFalse(bridge.nodeAction(staleRef, 16))
        assertEquals(0, staleNode.actionCallCount)

        assertFalse(bridge.nodeAction(999, 16))
        assertTrue(bridge.globalAction(1))
        assertFalse(bridge.globalAction(2))
    }

    @Test
    fun enforcesMaxNodesAndDepthAndSetsTruncated() {
        val n3 = FakeSnapshotNode(text = "n3")
        val n2 = FakeSnapshotNode(text = "n2", children = listOf(n3))
        val n1 = FakeSnapshotNode(text = "n1", children = listOf(n2))

        val bridge = ScreenBridge(
            rootProvider = { n1 },
            globalActionRunner = { false },
            isPaused = { false },
            packageAllowed = { true },
            activeWindowAllowed = { true }
        )

        val cappedNodes = bridge.snapshot(SnapshotOptions(maxNodes = 2, maxDepth = 10))!!
        assertTrue(cappedNodes.truncated)
        assertEquals(2, cappedNodes.count)
        assertFalse(n3.recycled)

        val cappedDepth = bridge.snapshot(SnapshotOptions(maxNodes = 10, maxDepth = 1))!!
        assertTrue(cappedDepth.truncated)
        assertEquals(2, cappedDepth.count)
    }

    @Test
    fun gestureDefaultsFailClosedAndChecksGateBeforeRunning() {
        var runnerCalls = 0
        val defaultBridge = ScreenBridge(
            rootProvider = { null },
            globalActionRunner = { false },
            gestureRunner = { _, _ ->
                runnerCalls++
                true
            }
        )
        val valid = GestureSpec(
            strokes = listOf(GestureStroke(listOf(GesturePoint(10f, 20f)))),
            durationMs = 50L
        )
        assertFalse(defaultBridge.gesture(valid))
        assertEquals(0, runnerCalls)

        val throwingGateBridge = ScreenBridge(
            rootProvider = { null },
            globalActionRunner = { false },
            isPaused = { false },
            gestureAllowed = { error("gate failure") },
            gestureRunner = { _, _ ->
                runnerCalls++
                true
            }
        )
        assertFalse(throwingGateBridge.gesture(valid))
        assertEquals(0, runnerCalls)

        var gateCalls = 0
        var received: GestureSpec? = null
        val allowedBridge = ScreenBridge(
            rootProvider = { null },
            globalActionRunner = { false },
            isPaused = { false },
            gestureAllowed = {
                gateCalls++
                true
            },
            gestureRunner = { spec, _ ->
                runnerCalls++
                received = spec
                true
            }
        )
        assertFalse(allowedBridge.gesture(valid, shouldAbort = { true }))
        assertEquals(0, gateCalls)
        assertEquals(0, runnerCalls)

        assertTrue(allowedBridge.gesture(valid))
        assertEquals(1, gateCalls)
        assertEquals(1, runnerCalls)
        assertEquals(valid, received)
    }

    @Test
    fun gestureRejectsInvalidSpecsBeforeGateOrRunner() {
        var gateCalls = 0
        var runnerCalls = 0
        val bridge = ScreenBridge(
            rootProvider = { null },
            globalActionRunner = { false },
            isPaused = { false },
            gestureAllowed = {
                gateCalls++
                true
            },
            gestureRunner = { _, _ ->
                runnerCalls++
                true
            }
        )
        val okPoint = GesturePoint(10f, 20f)
        val okStroke = GestureStroke(listOf(okPoint))
        val invalidSpecs = listOf(
            GestureSpec(emptyList(), 50L),
            GestureSpec(List(ScreenBridge.MAX_GESTURE_STROKES + 1) { okStroke }, 50L),
            GestureSpec(listOf(GestureStroke(emptyList())), 50L),
            GestureSpec(listOf(GestureStroke(List(ScreenBridge.MAX_POINTS_PER_STROKE + 1) { okPoint })), 50L),
            GestureSpec(listOf(GestureStroke(listOf(GesturePoint(-1f, 20f)))), 50L),
            GestureSpec(listOf(GestureStroke(listOf(GesturePoint(10f, Float.NaN)))), 50L),
            GestureSpec(listOf(GestureStroke(listOf(GesturePoint(Float.POSITIVE_INFINITY, 20f)))), 50L),
            GestureSpec(listOf(GestureStroke(listOf(GesturePoint(ScreenBridge.MAX_GESTURE_COORD + 1f, 20f)))), 50L),
            GestureSpec(listOf(okStroke), 0L),
            GestureSpec(listOf(okStroke), -10L),
            GestureSpec(listOf(okStroke), ScreenBridge.MAX_GESTURE_DURATION_MS + 1L)
        )
        for (spec in invalidSpecs) {
            assertFalse("Expected spec to be rejected: $spec", bridge.gesture(spec))
        }
        assertEquals(0, gateCalls)
        assertEquals(0, runnerCalls)
    }

    @Test
    fun defaultBridgeFailsClosedOnSnapshotNodeGlobalAndGesture() {
        val root = FakeSnapshotNode(text = "hello", isClickable = true)
        var rootCalls = 0
        var globalCalls = 0
        var gestureCalls = 0
        val bridge = ScreenBridge(
            rootProvider = {
                rootCalls++
                root
            },
            globalActionRunner = {
                globalCalls++
                true
            },
            gestureRunner = { _, _ ->
                gestureCalls++
                true
            }
        )
        val valid = GestureSpec(
            strokes = listOf(GestureStroke(listOf(GesturePoint(10f, 20f)))),
            durationMs = 50L
        )
        assertNull(bridge.snapshot())
        assertFalse(bridge.nodeAction(1, 16))
        assertFalse(bridge.globalAction(1))
        assertFalse(bridge.gesture(valid))
        assertEquals(0, rootCalls)
        assertEquals(0, globalCalls)
        assertEquals(0, gestureCalls)
    }

    @Test
    fun pausedBridgeAndDisallowedPackageBlockAndRecycleNodes() {
        val allowedNode = FakeSnapshotNode(packageName = "com.whatsapp", text = "ok", isClickable = true)
        val bankNode = FakeSnapshotNode(packageName = "com.example.bank", text = "balance", isClickable = true)
        var current = allowedNode
        var paused = false
        var globalCalls = 0
        var gestureCalls = 0
        val bridge = ScreenBridge(
            rootProvider = { current },
            globalActionRunner = {
                globalCalls++
                true
            },
            isPaused = { paused },
            packageAllowed = { it == "com.whatsapp" },
            activeWindowAllowed = { expected -> !paused && (expected == null || expected == current.packageName) },
            gestureAllowed = { !paused },
            gestureRunner = { _, _ ->
                gestureCalls++
                true
            }
        )
        val valid = GestureSpec(
            strokes = listOf(GestureStroke(listOf(GesturePoint(5f, 5f)))),
            durationMs = 50L
        )

        val snap = bridge.snapshot()!!
        val ref = snap.nodes!![0].ref!!
        assertEquals(1, bridge.retainedCount())

        paused = true
        assertFalse(bridge.nodeAction(ref, 16))
        assertFalse(bridge.globalAction(1))
        assertFalse(bridge.gesture(valid))
        assertNull(bridge.snapshot())
        assertTrue(allowedNode.recycled)
        assertEquals(0, bridge.retainedCount())
        assertEquals(0, globalCalls)
        assertEquals(0, gestureCalls)

        paused = false
        current = bankNode
        assertNull(bridge.snapshot())
        assertTrue(bankNode.recycled)
        assertEquals(0, bridge.retainedCount())
    }

    @Test
    fun nodeActionChecksSnapshottedPackageAndFailsClosedOnThrow() {
        val chatNode = FakeSnapshotNode(packageName = "com.whatsapp", text = "send", isClickable = true)
        var expectedSeen: String? = null
        var windowAllowed = true
        var throwGuard = false
        val bridge = ScreenBridge(
            rootProvider = { chatNode },
            globalActionRunner = { true },
            isPaused = { if (throwGuard) error("prefs error") else false },
            packageAllowed = { it == "com.whatsapp" },
            activeWindowAllowed = { expected ->
                expectedSeen = expected
                if (throwGuard) error("window error") else windowAllowed
            }
        )

        val snap = bridge.snapshot()!!
        val ref = snap.nodes!![0].ref!!

        assertTrue(bridge.nodeAction(ref, 16))
        assertEquals("com.whatsapp", expectedSeen)
        assertEquals(1, chatNode.actionCallCount)

        windowAllowed = false
        assertFalse(bridge.nodeAction(ref, 16))
        assertEquals(1, chatNode.actionCallCount)

        windowAllowed = true
        throwGuard = true
        assertFalse(bridge.nodeAction(ref, 16))
        assertFalse(bridge.globalAction(1))
        assertEquals(1, chatNode.actionCallCount)
    }

    @Test
    fun snapshotPackageOverrideStillRespectsPause() {
        val otherNode = FakeSnapshotNode(packageName = "com.other.app", text = "note")
        var paused = false
        val bridge = ScreenBridge(
            rootProvider = { otherNode },
            globalActionRunner = { false },
            isPaused = { paused },
            packageAllowed = { it == "com.whatsapp" },
            activeWindowAllowed = { false }
        )

        assertNull(bridge.snapshot())
        assertNotNull(bridge.snapshot(packageAllowedOverride = { it == "com.other.app" }))

        paused = true
        assertNull(bridge.snapshot(packageAllowedOverride = { true }))
    }

    @Test
    fun concurrentOwnerIdBucketsDoNotInvalidateEachOther() {
        val nodeA = FakeSnapshotNode(text = "from-A", isClickable = true)
        val nodeB = FakeSnapshotNode(text = "from-B", isClickable = true)
        var activeRoot = FakeSnapshotNode(children = listOf(nodeA))
        val bridge = ScreenBridge(
            rootProvider = { activeRoot },
            globalActionRunner = { false },
            isPaused = { false },
            packageAllowed = { true },
            activeWindowAllowed = { true }
        )

        val snapA = bridge.snapshot(ownerId = "cmdA")!!
        val refA = snapA.nodes!![0].ref!!

        activeRoot = FakeSnapshotNode(children = listOf(nodeB))
        val snapB = bridge.snapshot(ownerId = "cmdB")!!
        val refB = snapB.nodes!![0].ref!!

        // Snapshot B must not wipe cmdA's node ref, and clearing cmdB leaves cmdA intact.
        bridge.clear("cmdB")
        assertFalse(bridge.nodeAction(refB, 16, ownerId = "cmdB"))
        assertTrue(bridge.nodeAction(refA, 16, ownerId = "cmdA"))
        assertEquals(1, nodeA.actionCallCount)
        assertEquals(0, nodeB.actionCallCount)
    }
}
