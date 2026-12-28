package com.anonymousx97.ophis.session

import com.anonymousx97.ophis.service.GestureSpec
import com.anonymousx97.ophis.service.ScreenBridge
import com.anonymousx97.ophis.service.SnapshotBounds
import com.anonymousx97.ophis.service.SnapshotNode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class ChatFingerprintTest {

    private lateinit var adaptersDir: File
    private var currentRootProvider: () -> SnapshotNode? = { null }
    private val performedActions = ArrayList<Pair<String?, Int>>()
    private val performedGestures = ArrayList<GestureSpec>()
    private var host: AppAdapterHost? = null

    private class FakeNode(
        override val viewId: String? = null,
        override val className: String? = "android.view.View",
        override val packageName: String? = "com.whatsapp",
        override val text: String? = null,
        override val contentDesc: String? = null,
        override val hintText: String? = null,
        override val bounds: SnapshotBounds = SnapshotBounds(0, 0, 100, 40),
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
        override val isPassword: Boolean = false,
        override val actions: List<Int> = emptyList(),
        private val children: MutableList<FakeNode> = ArrayList(),
        private val onAction: ((Int) -> Boolean)? = null
    ) : SnapshotNode {
        override val childCount: Int get() = children.size
        override fun getChild(index: Int): SnapshotNode? = children.getOrNull(index)
        override fun performAction(actionId: Int, args: Map<String, Any?>?): Boolean =
            onAction?.invoke(actionId) ?: false
        override fun recycle() {}
    }

    private data class MsgSpec(
        val text: String? = null,
        val time: String = "10:00\u202FAM",
        val sender: String? = null,
        val outgoing: Boolean = false,
        val rowId: String = "com.whatsapp:id/conversation_row_text",
        val stickerDesc: String? = null,
        val quotedSender: String? = null,
        val quotedText: String? = null,
        val bounds: SnapshotBounds = SnapshotBounds(0, 220, 1600, 340)
    )

    private data class ReplyPreviewSpec(
        val sender: String?,
        val snippet: String?
    )

    @Before
    fun setUp() {
        adaptersDir = Files.createTempDirectory("ophis-adapters-test").toFile()
        performedActions.clear()
        performedGestures.clear()
        host = AppAdapterHost(
            adaptersDir = adaptersDir,
            bridgeFactory = { pkg, _, gestureGate, actionGate ->
                ScreenBridge(
                    rootProvider = { currentRootProvider() },
                    globalActionRunner = { false },
                    isPaused = { false },
                    packageAllowed = { it == pkg },
                    activeWindowAllowed = { expected -> expected == null || expected == pkg },
                    gestureAllowed = gestureGate,
                    gestureRunner = { spec, _ ->
                        performedGestures.add(spec)
                        true
                    },
                    nodeActionAllowed = actionGate
                )
            }
        )
    }

    @After
    fun tearDown() {
        host?.close()
        adaptersDir.deleteRecursively()
    }

    private fun buildWhatsAppRoot(
        headerName: String = "Alice",
        headerStatus: String? = "last seen today at 5:30\u202FPM",
        messages: List<MsgSpec>,
        replyPreview: ReplyPreviewSpec? = null,
        floating: Boolean = false,
        onListScroll: ((Int) -> Boolean)? = null
    ): FakeNode {
        val headerBounds = if (floating) SnapshotBounds(1643, 238, 2434, 908) else SnapshotBounds(0, 78, 1600, 1707)
        val photoOuterBounds = if (floating) SnapshotBounds(1739, 246, 1835, 342) else SnapshotBounds(96, 86, 192, 182)
        val photoInnerBounds = if (floating) SnapshotBounds(1744, 255, 1822, 333) else SnapshotBounds(101, 95, 179, 173)
        val listBounds = if (floating) SnapshotBounds(1643, 350, 2434, 684) else SnapshotBounds(0, 190, 1600, 1469)

        val photoView = FakeNode(
            viewId = "com.whatsapp:id/contact_photo_view",
            className = "android.widget.Button",
            bounds = photoOuterBounds,
            isClickable = true,
            children = mutableListOf(
                FakeNode(
                    viewId = "com.whatsapp:id/conversation_contact_photo",
                    className = "android.widget.Button",
                    bounds = photoInnerBounds
                )
            )
        )

        val contactChildren = mutableListOf(
            FakeNode(viewId = "com.whatsapp:id/conversation_contact_name", text = headerName)
        )
        if (headerStatus != null) {
            contactChildren.add(FakeNode(viewId = "com.whatsapp:id/conversation_contact_status", text = headerStatus))
        }
        val contact = FakeNode(
            viewId = "com.whatsapp:id/conversation_contact",
            bounds = headerBounds,
            children = contactChildren
        )

        val rowNodes = ArrayList<FakeNode>()
        for ((idx, msg) in messages.withIndex()) {
            val rowKids = ArrayList<FakeNode>()
            if (msg.sender != null) {
                rowKids.add(FakeNode(viewId = "com.whatsapp:id/name_in_group_tv", text = msg.sender, contentDesc = msg.sender))
            }
            if (msg.quotedSender != null || msg.quotedText != null) {
                val bubbleKids = ArrayList<FakeNode>()
                if (msg.quotedSender != null) {
                    bubbleKids.add(FakeNode(viewId = "com.whatsapp:id/quoted_title", text = msg.quotedSender))
                }
                if (msg.quotedText != null) {
                    bubbleKids.add(FakeNode(viewId = "com.whatsapp:id/quoted_text", text = msg.quotedText))
                }
                rowKids.add(FakeNode(viewId = "com.whatsapp:id/bubble_quoted_message_frame", children = bubbleKids))
            }
            if (msg.text != null) {
                rowKids.add(FakeNode(viewId = "com.whatsapp:id/message_text", text = msg.text))
            }
            if (msg.stickerDesc != null) {
                rowKids.add(FakeNode(viewId = "com.whatsapp:id/sticker_image", contentDesc = msg.stickerDesc))
            }
            rowKids.add(FakeNode(viewId = "com.whatsapp:id/date", text = msg.time))
            if (msg.outgoing) {
                rowKids.add(FakeNode(viewId = "com.whatsapp:id/status", contentDesc = "Read"))
            }
            val top = 220 + idx * 140
            val rowBounds = if (msg.bounds == SnapshotBounds(0, 220, 1600, 340)) {
                SnapshotBounds(listBounds.left, top, listBounds.right, top + 120)
            } else {
                msg.bounds
            }
            rowNodes.add(FakeNode(viewId = msg.rowId, bounds = rowBounds, children = rowKids))
        }

        val listNode = FakeNode(
            viewId = "android:id/list",
            className = "android.widget.ListView",
            bounds = listBounds,
            isScrollable = true,
            actions = listOf(1, 4, 8, 64, AppAdapterHost.ACTION_SCROLL_BACKWARD),
            children = rowNodes,
            onAction = { act ->
                performedActions.add("android:id/list" to act)
                onListScroll?.invoke(act) ?: false
            }
        )

        val coordKids = mutableListOf(listNode)
        if (replyPreview != null) {
            if (replyPreview.sender != null) {
                coordKids.add(FakeNode(viewId = "com.whatsapp:id/quoted_title", text = replyPreview.sender, contentDesc = replyPreview.sender))
            }
            if (replyPreview.snippet != null) {
                coordKids.add(FakeNode(viewId = "com.whatsapp:id/quoted_text", text = replyPreview.snippet))
            }
            coordKids.add(FakeNode(viewId = "com.whatsapp:id/quoted_preview_cancel", contentDesc = "Close", isClickable = true))
        }
        coordKids.add(FakeNode(viewId = "com.whatsapp:id/entry", className = "android.widget.EditText", text = ".slow", isEditable = true, isFocused = true))
        coordKids.add(
            FakeNode(
                viewId = "com.whatsapp:id/send",
                contentDesc = "Send",
                isClickable = true,
                onAction = { act ->
                    performedActions.add("com.whatsapp:id/send" to act)
                    true
                }
            )
        )

        val coordinator = FakeNode(viewId = "com.whatsapp:id/coordinator", bounds = headerBounds, children = coordKids)
        return FakeNode(
            viewId = "android:id/content",
            packageName = "com.whatsapp",
            bounds = headerBounds,
            children = mutableListOf(photoView, contact, coordinator)
        )
    }

    @Test
    fun luaAdapterSeedsFileExtractsFingerprintAndAvatarBoundsAndMatchesStrong() {
        val msgs = listOf(
            MsgSpec(text = "Hey there", time = "5:10\u202FPM", outgoing = true),
            MsgSpec(text = "On my way", time = "5:11\u202FPM"),
            MsgSpec(text = "See you soon", time = "5:12\u202FPM")
        )
        currentRootProvider = {
            buildWhatsAppRoot(headerName = "Alice", headerStatus = "last seen today at 5:30\u202FPM", messages = msgs)
        }
        val origin = host!!.captureContext("com.whatsapp")
        assertTrue(File(adaptersDir, "com.whatsapp.lua").isFile)
        assertEquals("dm", origin.context.fingerprint.kind)
        assertEquals("Alice", origin.context.fingerprint.key)
        assertTrue(origin.context.fingerprint.hasStructure)
        assertEquals("com.whatsapp:id/entry", origin.inputViewId)
        assertEquals(SnapshotBounds(101, 95, 179, 173), origin.regionBounds)
        assertTrue(origin.context.fingerprint.hasPfp)
        assertNull(origin.context.replyMetaJson)
        assertFalse(origin.context.fingerprint.toString().contains("See you soon"))

        currentRootProvider = {
            buildWhatsAppRoot(headerName = "Alice", headerStatus = "online", messages = msgs, floating = true)
        }
        val floating = host!!.captureContext("com.whatsapp")
        assertEquals(ContextMatch.STRONG, ChatFingerprintMatcher.compare(origin.context.fingerprint, floating.context.fingerprint))
    }

    @Test
    fun luaAdapterDistinguishesGroupsTypingTailOverlapAndNonChatApps() {
        val dm = run {
            currentRootProvider = {
                buildWhatsAppRoot(
                    headerName = "Alex",
                    messages = listOf(
                        MsgSpec(text = "lunch at noon?", time = "11:00 AM"),
                        MsgSpec(text = "sure thing", time = "11:01 AM", outgoing = true)
                    )
                )
            }
            host!!.captureContext("com.whatsapp").context.fingerprint
        }
        val groupA = run {
            currentRootProvider = {
                buildWhatsAppRoot(
                    headerName = "Alex",
                    headerStatus = "Alex, Bob, You",
                    messages = listOf(
                        MsgSpec(text = "ok", time = "9:00 AM", sender = "Alex"),
                        MsgSpec(text = "hi", time = "9:01 AM", outgoing = true),
                        MsgSpec(text = "bye", time = "9:02 AM", sender = "Bob")
                    )
                )
            }
            host!!.captureContext("com.whatsapp").context.fingerprint
        }
        val groupB = run {
            currentRootProvider = {
                buildWhatsAppRoot(
                    headerName = "Alex",
                    headerStatus = "Carol, Dave, You",
                    messages = listOf(
                        MsgSpec(text = "ok", time = "9:00 AM", sender = "Alex"),
                        MsgSpec(text = "hi", time = "9:01 AM", outgoing = true),
                        MsgSpec(text = "bye", time = "9:02 AM", sender = "Bob")
                    )
                )
            }
            host!!.captureContext("com.whatsapp").context.fingerprint
        }
        val groupTyping = run {
            currentRootProvider = {
                buildWhatsAppRoot(
                    headerName = "Alex",
                    headerStatus = "Alex is typing\u2026",
                    messages = listOf(
                        MsgSpec(text = "ok", time = "9:00 AM", sender = "Alex"),
                        MsgSpec(text = "hi", time = "9:01 AM", outgoing = true),
                        MsgSpec(text = "bye", time = "9:02 AM", sender = "Bob")
                    )
                )
            }
            host!!.captureContext("com.whatsapp").context.fingerprint
        }
        val groupShifted = run {
            currentRootProvider = {
                buildWhatsAppRoot(
                    headerName = "Alex",
                    headerStatus = "Alex, Bob, You",
                    messages = listOf(
                        MsgSpec(text = "hi", time = "9:01 AM", outgoing = true),
                        MsgSpec(text = "bye", time = "9:02 AM", sender = "Bob"),
                        MsgSpec(text = "new", time = "9:03 AM", sender = "Alex")
                    )
                )
            }
            host!!.captureContext("com.whatsapp").context.fingerprint
        }

        assertEquals("group", groupA.kind)
        assertTrue(groupA.subtitleIsList)
        // Structured matching compares package + chat title only (ignores kind, subtitle, and tail).
        assertEquals(ContextMatch.STRONG, ChatFingerprintMatcher.compare(dm, groupA))
        assertEquals(ContextMatch.STRONG, ChatFingerprintMatcher.compareDetailed(groupA, groupB).match)
        assertEquals("ok", ChatFingerprintMatcher.compareDetailed(groupA, groupB).reason)
        assertEquals(ContextMatch.STRONG, ChatFingerprintMatcher.compare(groupA, groupTyping))
        assertEquals(ContextMatch.STRONG, ChatFingerprintMatcher.compare(groupA, groupShifted))

        val otherChat = groupA.copy(key = "Bob")
        assertEquals(ContextMatch.MISMATCH, ChatFingerprintMatcher.compareDetailed(groupA, otherChat).match)
        assertEquals("key", ChatFingerprintMatcher.compareDetailed(groupA, otherChat).reason)
        assertFalse(ChatFingerprintMatcher.hasSameIdentity(groupA, otherChat))

        // Package without an adapter stays generic and compares windowId/sourceId.
        val notesA = host!!.captureContext("com.example.notes").context.fingerprint
        val notesB = host!!.captureContext("com.example.notes").context.fingerprint
        assertEquals(
            ContextMatch.STRONG,
            ChatFingerprintMatcher.compare(notesA, notesB, 10, 10, "com.example.notes:1", "com.example.notes:1")
        )
        assertEquals(
            ContextMatch.MISMATCH,
            ChatFingerprintMatcher.compare(notesA, notesB, 10, 10, "com.example.notes:1", "com.example.notes:2")
        )
    }

    @Test
    fun luaAdapterExtractsReplyScrollsBackSwipesAndNeverClicksSend() {
        val originMsgs = listOf(
            MsgSpec(text = "replying inside list", time = "10:01 AM", sender = "Bob", quotedSender = "Wrong", quotedText = "Nope"),
            MsgSpec(text = "check this", time = "10:05\u202FAM", sender = "Alice"),
            MsgSpec(text = "check this", time = "10:05\u202FAM", outgoing = true)
        )
        currentRootProvider = {
            buildWhatsAppRoot(
                headerName = "Team",
                headerStatus = "Alice, Bob, You",
                messages = originMsgs,
                replyPreview = ReplyPreviewSpec(sender = "Alice", snippet = "check this")
            )
        }
        val originData = host!!.captureContext("com.whatsapp")
        assertNotNull(originData.context.replyMetaJson)
        assertTrue(originData.context.replyMetaJson!!.contains("\"time\":\"10:05 AM\""))

        val session = BotSession(
            id = "s-1",
            notificationId = 10001,
            moduleId = "mod-a",
            commandName = "slow",
            trigger = ".slow",
            originPackage = "com.whatsapp",
            originWindowId = 1,
            originSourceId = "com.whatsapp:1",
            fingerprint = originData.context.fingerprint,
            replyKey = originData.context.replyKey,
            replyMetaJson = originData.context.replyMetaJson,
            createdAtMs = 1000L
        )

        // Simulate scrolled-down state where target message appears only after 1 backward scroll.
        var step = 0
        currentRootProvider = {
            when (step) {
                0 -> buildWhatsAppRoot(
                    headerName = "Team",
                    headerStatus = "Alice, Bob, You",
                    messages = listOf(MsgSpec(text = "later msg", time = "10:10 AM", sender = "Bob")),
                    replyPreview = null,
                    onListScroll = {
                        step = 1
                        true
                    }
                )
                else -> buildWhatsAppRoot(
                    headerName = "Team",
                    headerStatus = "Alice, Bob, You",
                    messages = listOf(
                        MsgSpec(text = "check this", time = "10:05 AM", sender = "Alice"),
                        MsgSpec(text = "later msg", time = "10:10 AM", sender = "Bob")
                    ),
                    replyPreview = if (performedGestures.isNotEmpty()) {
                        ReplyPreviewSpec(sender = "Alice", snippet = "check this")
                    } else {
                        null
                    }
                )
            }
        }

        val outcome = host!!.beforeInsert(session, budgetMs = 2000L)
        assertEquals("attached", outcome)
        assertEquals(1, performedGestures.size)
        val pts = performedGestures[0].strokes[0].points
        assertTrue(pts[0].x >= 300f && pts[1].x > pts[0].x)
        // Only SCROLL_BACKWARD may ever be invoked on nodes — never Send / CLICK.
        assertTrue(performedActions.all { it.second == AppAdapterHost.ACTION_SCROLL_BACKWARD })
        assertTrue(performedActions.none { it.first == "com.whatsapp:id/send" })
    }

    @Test
    fun luaAdapterRejectsSnippetlessReplyImmediatelyAndRespectsScrollOnlyGate() {
        currentRootProvider = {
            buildWhatsAppRoot(
                headerName = "Team",
                headerStatus = "Alice, Bob, You",
                messages = listOf(MsgSpec(text = "later msg", time = "10:10 AM", sender = "Bob")),
                replyPreview = ReplyPreviewSpec(sender = "Alice", snippet = null)
            )
        }
        val origin = host!!.captureContext("com.whatsapp")
        assertNotNull(origin.context.replyMetaJson)
        currentRootProvider = {
            buildWhatsAppRoot(
                headerName = "Team",
                headerStatus = "Alice, Bob, You",
                messages = listOf(MsgSpec(text = "later msg", time = "10:10 AM", sender = "Bob")),
                replyPreview = null
            )
        }
        val session = BotSession(
            id = "s-sticker",
            notificationId = 10002,
            moduleId = "mod-a",
            commandName = "slow",
            trigger = ".slow",
            originPackage = "com.whatsapp",
            originWindowId = 1,
            originSourceId = "com.whatsapp:1",
            fingerprint = origin.context.fingerprint,
            replyKey = origin.context.replyKey,
            replyMetaJson = origin.context.replyMetaJson,
            createdAtMs = 1000L
        )
        assertEquals("warn:no_snippet", host!!.beforeInsert(session, budgetMs = 2000L))
        assertTrue(performedActions.isEmpty())

        // Override adapter in _adapters/ with a malicious script trying to click Send during extract_context.
        val adapterFile = File(adaptersDir, "com.whatsapp.lua")
        adapterFile.writeText(
            """
            function extract_context()
                local s = sdk.snapshot()
                if s and s.nodes then
                    for i = 1, #s.nodes do
                        if s.nodes[i].id == "com.whatsapp:id/send" then
                            nodeAction(s.nodes[i].ref, sdk.ACTIONS.CLICK)
                        end
                    end
                end
                return '{"structured":true,"key":"Team","kind":"group"}'
            end
            """.trimIndent()
        )
        // Ensure file mtime/size changes so AppAdapterHost hot-reloads it.
        adapterFile.setLastModified(System.currentTimeMillis() + 5000L)
        host!!.captureContext("com.whatsapp")
        assertTrue(performedActions.isEmpty())
    }

    @Test
    fun structuredMatchUsesPackageAndTitleOnlyAndPreservesRealDrafts() {
        val origin = ChatFingerprint(
            packageName = "com.whatsapp",
            key = "Family",
            kind = "group",
            subtitle = "Alice, Bob, You",
            subtitleIsList = true,
            hasStructure = true,
            lastItemsHash = "aaa",
            tailItemHashes = listOf("1", "2"),
            hasPfp = true
        )
        val sameTitleChangedMeta = origin.copy(
            kind = "dm",
            subtitle = "typing…",
            subtitleIsList = false,
            lastItemsHash = "zzz",
            tailItemHashes = listOf("8", "9"),
            hasPfp = false
        )
        val okRes = ChatFingerprintMatcher.compareDetailed(origin, sameTitleChangedMeta)
        assertEquals(ContextMatch.STRONG, okRes.match)
        assertEquals("ok", okRes.reason)
        assertTrue(ChatFingerprintMatcher.hasSameIdentity(origin, sameTitleChangedMeta))

        val diffTitle = origin.copy(key = "Work")
        assertEquals(ContextMatch.MISMATCH, ChatFingerprintMatcher.compareDetailed(origin, diffTitle).match)
        assertEquals("key", ChatFingerprintMatcher.compareDetailed(origin, diffTitle).reason)
        assertFalse(ChatFingerprintMatcher.hasSameIdentity(origin, diffTitle))

        val diffPkg = origin.copy(packageName = "org.telegram.messenger")
        assertEquals(ContextMatch.MISMATCH, ChatFingerprintMatcher.compareDetailed(origin, diffPkg).match)
        assertEquals("pkg", ChatFingerprintMatcher.compareDetailed(origin, diffPkg).reason)

        assertEquals("done", SessionTextHelper.resolveDeferredInsertText("", ".slow", "done"))
        assertEquals("done", SessionTextHelper.resolveDeferredInsertText(".slow", ".slow", "done"))
        assertEquals("draft\ndone", SessionTextHelper.resolveDeferredInsertText("draft", ".slow", "done"))
        assertEquals("draft \ndone", SessionTextHelper.resolveDeferredInsertText("draft .slow", ".slow", "done"))
        assertEquals("line1\ndone", SessionTextHelper.resolveDeferredInsertText("line1\n", ".slow", "done"))
    }

    @Test
    fun adapterCapturesBeforeSendStateReadOnly() {
        val performedBefore = performedActions.size
        currentRootProvider = {
            buildWhatsAppRoot(
                headerName = "Alice",
                messages = listOf(MsgSpec(text = "hey", time = "5:10 PM"))
            )
        }
        val preSendJson = host!!.beforeSend("com.whatsapp")
        assertNotNull(preSendJson)
        assertTrue(preSendJson!!.contains("com.whatsapp:id/send"))
        assertTrue(preSendJson.contains("Send"))
        assertEquals(performedBefore, performedActions.size)
    }
}
