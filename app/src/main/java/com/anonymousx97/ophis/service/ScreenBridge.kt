package com.anonymousx97.ophis.service

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

internal data class SnapshotBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

internal data class GesturePoint(
    val x: Float,
    val y: Float
)

internal data class GestureStroke(
    val points: List<GesturePoint>
)

internal data class GestureSpec(
    val strokes: List<GestureStroke>,
    val durationMs: Long
)

private const val MAX_ACTION_ARGS = 32

/** Parses a JSON array of `[[x, y], ...]` strokes into a [GestureSpec], or null if invalid. */
internal fun parseGestureStrokes(strokesArr: JSONArray?, durationMs: Long): GestureSpec? {
    if (strokesArr == null || strokesArr.length() == 0 || strokesArr.length() > ScreenBridge.MAX_GESTURE_STROKES) {
        return null
    }
    val strokes = ArrayList<GestureStroke>(strokesArr.length())
    for (i in 0 until strokesArr.length()) {
        val ptsArr = strokesArr.optJSONArray(i) ?: return null
        if (ptsArr.length() == 0 || ptsArr.length() > ScreenBridge.MAX_POINTS_PER_STROKE) {
            return null
        }
        val pts = ArrayList<GesturePoint>(ptsArr.length())
        for (j in 0 until ptsArr.length()) {
            val pt = ptsArr.optJSONArray(j) ?: return null
            if (pt.length() != 2) return null
            val x = pt.optDouble(0, Double.NaN)
            val y = pt.optDouble(1, Double.NaN)
            if (x.isNaN() || x.isInfinite() || y.isNaN() || y.isInfinite()) return null
            pts.add(GesturePoint(x.toFloat(), y.toFloat()))
        }
        strokes.add(GestureStroke(pts))
    }
    return GestureSpec(strokes, durationMs)
}

/** Extracts up to [MAX_ACTION_ARGS] primitive entries from a JSON object. */
internal fun parseActionArgsObject(json: JSONObject?): Map<String, Any?>? {
    if (json == null) return null
    val map = HashMap<String, Any?>()
    val keys = json.keys()
    while (keys.hasNext() && map.size < MAX_ACTION_ARGS) {
        val key = keys.next()
        val value = json.opt(key)
        when (value) {
            is Boolean, is Int, is Long, is Float, is Double, is String -> map[key] = value
        }
    }
    return map.takeIf { it.isNotEmpty() }
}

internal data class SnapshotOptions(
    val raw: Boolean = false,
    val tree: Boolean = false,
    val maxNodes: Int = ScreenBridge.DEFAULT_MAX_NODES,
    val maxDepth: Int = ScreenBridge.DEFAULT_MAX_DEPTH
)

internal data class SnapshotEntry(
    val ref: Int?,
    val parentRef: Int?,
    val depth: Int,
    val viewId: String?,
    val className: String?,
    val packageName: String?,
    val text: String?,
    val contentDesc: String?,
    val hintText: String?,
    val bounds: SnapshotBounds,
    val actions: List<Int>,
    val isClickable: Boolean,
    val isLongClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val isFocusable: Boolean,
    val isFocused: Boolean,
    val isCheckable: Boolean,
    val isChecked: Boolean,
    val isSelected: Boolean,
    val isEnabled: Boolean,
    val isVisible: Boolean,
    val isPassword: Boolean,
    val children: List<SnapshotEntry> = emptyList()
)

internal data class ScreenSnapshot(
    val packageName: String?,
    val truncated: Boolean,
    val count: Int,
    val nodes: List<SnapshotEntry>?,
    val root: SnapshotEntry?
)

/**
 * Minimal seam over [AccessibilityNodeInfo] so snapshot traversal, redaction, recycling,
 * and action guards can be unit-tested with fake nodes.
 */
internal interface SnapshotNode {
    val viewId: String?
    val className: String?
    val packageName: String?
    val text: String?
    val contentDesc: String?
    val hintText: String?
    val bounds: SnapshotBounds
    val isClickable: Boolean
    val isLongClickable: Boolean
    val isEditable: Boolean
    val isScrollable: Boolean
    val isFocusable: Boolean
    val isFocused: Boolean
    val isCheckable: Boolean
    val isChecked: Boolean
    val isSelected: Boolean
    val isEnabled: Boolean
    val isVisible: Boolean
    val isPassword: Boolean
    val actions: List<Int>
    val childCount: Int

    fun getChild(index: Int): SnapshotNode?
    fun refresh(): Boolean = true
    fun performAction(actionId: Int, args: Map<String, Any?>?): Boolean
    fun recycle()
}

/**
 * Generic screen-reading and node-action bridge shared by Lua and `.dump`.
 *
 * Security and lifecycle invariants:
 * - Always recycles nodes from the previous snapshot before capturing a new one, and on [clear].
 * - Redacts text/contentDesc/hintText and prunes children on `isPassword` nodes, and does not
 *   retain password nodes in [retainedNodes].
 * - Re-checks `refresh()` and `!isPassword` before calling `performAction` (TOCTOU guard).
 * - Enforces node and depth caps so Binder calls and RAM stay bounded.
 * - Never call [snapshot] on the main thread.
 */
internal class ScreenBridge(
    private val rootProvider: () -> SnapshotNode?,
    private val globalActionRunner: (Int) -> Boolean,
    private val isPaused: () -> Boolean = { true },
    private val packageAllowed: (String?) -> Boolean = { false },
    private val activeWindowAllowed: (String?) -> Boolean = { false },
    private val gestureAllowed: () -> Boolean = { false },
    private val gestureRunner: (GestureSpec, () -> Boolean) -> Boolean = { _, _ -> false },
    private val nodeActionAllowed: (Int) -> Boolean = { true }
) {
    companion object {
        const val DEFAULT_MAX_NODES = 600
        const val MAX_ALLOWED_NODES = 1500
        const val DEFAULT_MAX_DEPTH = 40
        const val MAX_ALLOWED_DEPTH = 64
        const val REDACTED_TEXT = "[REDACTED]"
        const val DEFAULT_GESTURE_DURATION_MS = 100L
        const val MIN_GESTURE_DURATION_MS = 1L
        const val MAX_GESTURE_DURATION_MS = 5_000L
        const val MAX_GESTURE_STROKES = 10
        const val MAX_POINTS_PER_STROKE = 64
        const val MAX_GESTURE_COORD = 16_384f
        const val GESTURE_CALLBACK_GRACE_MS = 1_000L
        const val DEFAULT_OWNER_ID = "default"
    }

    private class RefBucket(
        val nodes: HashMap<Int, SnapshotNode> = HashMap(),
        var packageName: String? = null
    )

    private val lock = Any()
    private val buckets = HashMap<String, RefBucket>()
    private var nextRef = 1

    fun snapshot(
        options: SnapshotOptions = SnapshotOptions(),
        packageAllowedOverride: ((String?) -> Boolean)? = null,
        ownerId: String = DEFAULT_OWNER_ID
    ): ScreenSnapshot? = synchronized(lock) {
        clearBucketLocked(ownerId)
        val bucket = RefBucket()
        if (safeBool(default = true) { isPaused() }) return null
        val root = try {
            rootProvider()
        } catch (_: Exception) {
            null
        } ?: return null

        val rootPackage = safeRead { root.packageName }
        val allowPackage = packageAllowedOverride ?: packageAllowed
        if (!safeBool(default = false) { allowPackage(rootPackage) }) {
            root.safeRecycle()
            return null
        }

        val maxNodes = options.maxNodes.coerceIn(1, MAX_ALLOWED_NODES)
        val maxDepth = options.maxDepth.coerceIn(1, MAX_ALLOWED_DEPTH)
        var visited = 0
        var truncated = false
        val flatNodes = if (options.tree) null else ArrayList<SnapshotEntry>()

        fun retain(node: SnapshotNode): Int {
            val ref = nextRef
            nextRef = if (nextRef == Int.MAX_VALUE) 1 else nextRef + 1
            bucket.nodes[ref] = node
            return ref
        }

        fun buildEntry(
            node: SnapshotNode,
            depth: Int,
            parentRef: Int?,
            isRoot: Boolean,
            forceKeep: Boolean
        ): List<SnapshotEntry> {
            if (visited >= maxNodes || depth > maxDepth) {
                truncated = true
                node.safeRecycle()
                return emptyList()
            }
            visited++

            val isPassword = try {
                node.isPassword
            } catch (_: Exception) {
                node.safeRecycle()
                return emptyList()
            }

            try {
                val viewId = safeRead { node.viewId }?.takeIf { it.isNotBlank() }
                val className = safeRead { node.className }?.takeIf { it.isNotBlank() }
                val pkg = safeRead { node.packageName }?.takeIf { it.isNotBlank() }
                val rawText = if (isPassword) null else safeRead { node.text }
                val rawDesc = if (isPassword) null else safeRead { node.contentDesc }
                val rawHint = if (isPassword) null else safeRead { node.hintText }
                val hasRawDesc = if (isPassword) !safeRead { node.contentDesc }.isNullOrEmpty() else false

                val isClickable = safeBool { node.isClickable }
                val isLongClickable = safeBool { node.isLongClickable }
                val isEditable = safeBool { node.isEditable }
                val isScrollable = safeBool { node.isScrollable }
                val isFocusable = safeBool { node.isFocusable }
                val isFocused = safeBool { node.isFocused }
                val isCheckable = safeBool { node.isCheckable }
                val isChecked = safeBool { node.isChecked }
                val isSelected = safeBool { node.isSelected }
                val isEnabled = safeBool(default = true) { node.isEnabled }
                val isVisible = safeBool(default = true) { node.isVisible }

                val keep = forceKeep || options.raw || (options.tree && isRoot) || isMeaningful(
                    viewId = viewId,
                    text = rawText,
                    desc = rawDesc,
                    hint = rawHint,
                    isPassword = isPassword,
                    isEditable = isEditable,
                    isClickable = isClickable,
                    isLongClickable = isLongClickable,
                    isScrollable = isScrollable,
                    isCheckable = isCheckable,
                    isFocused = isFocused,
                    isSelected = isSelected
                )

                val ref = if (keep && !isPassword) retain(node) else null
                val nextParentRef = ref ?: parentRef
                val childCount = if (isPassword) 0 else safeInt { node.childCount }

                val entry = if (keep) {
                    SnapshotEntry(
                        ref = ref,
                        parentRef = parentRef,
                        depth = depth,
                        viewId = viewId,
                        className = className,
                        packageName = pkg,
                        text = if (isPassword) REDACTED_TEXT else rawText,
                        contentDesc = if (hasRawDesc) REDACTED_TEXT else rawDesc,
                        hintText = rawHint,
                        bounds = safeBounds { node.bounds },
                        actions = if (isPassword) emptyList() else safeList { node.actions },
                        isClickable = isClickable,
                        isLongClickable = isLongClickable,
                        isEditable = isEditable,
                        isScrollable = isScrollable,
                        isFocusable = isFocusable,
                        isFocused = isFocused,
                        isCheckable = isCheckable,
                        isChecked = isChecked,
                        isSelected = isSelected,
                        isEnabled = isEnabled,
                        isVisible = isVisible,
                        isPassword = isPassword
                    )
                } else {
                    null
                }

                // Append in pre-order for flat snapshots before descending into children.
                if (entry != null && flatNodes != null) {
                    flatNodes.add(entry)
                }

                val keptChildren = if (options.tree) ArrayList<SnapshotEntry>() else null
                for (i in 0 until childCount) {
                    if (visited >= maxNodes) {
                        truncated = true
                        break
                    }
                    if (depth >= maxDepth) {
                        truncated = true
                        break
                    }
                    val child = try {
                        node.getChild(i)
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    val built = buildEntry(
                        node = child,
                        depth = depth + 1,
                        parentRef = nextParentRef,
                        isRoot = false,
                        forceKeep = false
                    )
                    if (keptChildren != null && built.isNotEmpty()) {
                        keptChildren.addAll(built)
                    }
                }

                if (ref == null) {
                    node.safeRecycle()
                }

                return if (entry != null) {
                    if (keptChildren != null) {
                        listOf(entry.copy(children = keptChildren))
                    } else {
                        listOf(entry)
                    }
                } else {
                    keptChildren ?: emptyList()
                }
            } catch (_: Exception) {
                if (bucket.nodes.values.none { it === node }) {
                    node.safeRecycle()
                }
                return emptyList()
            }
        }

        val rootEntries = buildEntry(
            node = root,
            depth = 0,
            parentRef = null,
            isRoot = true,
            forceKeep = options.tree
        )

        val count = if (flatNodes != null) {
            flatNodes.size
        } else {
            countTree(rootEntries.firstOrNull())
        }

        if (bucket.nodes.isNotEmpty()) {
            bucket.packageName = rootPackage
            buckets[ownerId] = bucket
        }

        return ScreenSnapshot(
            packageName = rootPackage,
            truncated = truncated,
            count = count,
            nodes = flatNodes,
            root = if (options.tree) rootEntries.firstOrNull() else null
        )
    }

    fun nodeAction(
        ref: Int,
        actionId: Int,
        args: Map<String, Any?>? = null,
        ownerId: String = DEFAULT_OWNER_ID
    ): Boolean = synchronized(lock) {
        if (safeBool(default = true) { isPaused() }) return false
        if (!safeBool(default = false) { nodeActionAllowed(actionId) }) return false
        val bucket = buckets[ownerId] ?: return false
        val node = bucket.nodes[ref] ?: return false
        val expectedPackage = bucket.packageName
        if (!safeBool(default = false) { activeWindowAllowed(expectedPackage) }) return false
        return try {
            if (!node.refresh()) return false
            if (node.isPassword) return false
            node.performAction(actionId, args)
        } catch (_: Exception) {
            false
        }
    }

    fun globalAction(actionId: Int): Boolean {
        if (safeBool(default = true) { isPaused() }) return false
        if (!safeBool(default = false) { activeWindowAllowed(null) }) return false
        return try {
            globalActionRunner(actionId)
        } catch (_: Exception) {
            false
        }
    }

    fun gesture(spec: GestureSpec, shouldAbort: () -> Boolean = { false }): Boolean {
        if (shouldAbort()) return false
        if (!isValidGestureSpec(spec)) return false
        if (safeBool(default = true) { isPaused() }) return false
        val allowed = try {
            gestureAllowed()
        } catch (_: Exception) {
            false
        }
        if (!allowed) return false
        return try {
            gestureRunner(spec, shouldAbort)
        } catch (_: Exception) {
            false
        }
    }

    private fun isValidGestureSpec(spec: GestureSpec): Boolean {
        if (spec.durationMs !in MIN_GESTURE_DURATION_MS..MAX_GESTURE_DURATION_MS) return false
        if (spec.strokes.isEmpty() || spec.strokes.size > MAX_GESTURE_STROKES) return false
        for (stroke in spec.strokes) {
            if (stroke.points.isEmpty() || stroke.points.size > MAX_POINTS_PER_STROKE) return false
            for (pt in stroke.points) {
                if (pt.x.isNaN() || pt.x.isInfinite() || pt.y.isNaN() || pt.y.isInfinite()) {
                    return false
                }
                if (pt.x < 0f || pt.x > MAX_GESTURE_COORD || pt.y < 0f || pt.y > MAX_GESTURE_COORD) {
                    return false
                }
            }
        }
        return true
    }

    fun clear() = synchronized(lock) {
        for (bucket in buckets.values) {
            for (node in bucket.nodes.values) {
                node.safeRecycle()
            }
            bucket.nodes.clear()
        }
        buckets.clear()
    }

    fun clear(ownerId: String) = synchronized(lock) {
        clearBucketLocked(ownerId)
    }

    internal fun retainedCount(): Int = synchronized(lock) {
        var total = 0
        for (bucket in buckets.values) {
            total += bucket.nodes.size
        }
        total
    }

    internal fun retainedCount(ownerId: String): Int = synchronized(lock) {
        buckets[ownerId]?.nodes?.size ?: 0
    }

    private fun clearBucketLocked(ownerId: String) {
        val bucket = buckets.remove(ownerId) ?: return
        for (node in bucket.nodes.values) {
            node.safeRecycle()
        }
        bucket.nodes.clear()
    }

    private fun isMeaningful(
        viewId: String?,
        text: String?,
        desc: String?,
        hint: String?,
        isPassword: Boolean,
        isEditable: Boolean,
        isClickable: Boolean,
        isLongClickable: Boolean,
        isScrollable: Boolean,
        isCheckable: Boolean,
        isFocused: Boolean,
        isSelected: Boolean
    ): Boolean =
        viewId != null ||
            !text.isNullOrBlank() ||
            !desc.isNullOrBlank() ||
            !hint.isNullOrBlank() ||
            isPassword ||
            isEditable ||
            isClickable ||
            isLongClickable ||
            isScrollable ||
            isCheckable ||
            isFocused ||
            isSelected

    private fun countTree(entry: SnapshotEntry?): Int {
        if (entry == null) return 0
        var total = 1
        for (child in entry.children) {
            total += countTree(child)
        }
        return total
    }

    private fun SnapshotNode.safeRecycle() {
        try {
            recycle()
        } catch (_: Exception) {
        }
    }

    private inline fun safeRead(block: () -> String?): String? =
        try {
            block()
        } catch (_: Exception) {
            null
        }

    private inline fun safeBool(default: Boolean = false, block: () -> Boolean): Boolean =
        try {
            block()
        } catch (_: Exception) {
            default
        }

    private inline fun safeInt(block: () -> Int): Int =
        try {
            block()
        } catch (_: Exception) {
            0
        }

    private inline fun safeList(block: () -> List<Int>): List<Int> =
        try {
            block()
        } catch (_: Exception) {
            emptyList()
        }

    private inline fun safeBounds(block: () -> SnapshotBounds): SnapshotBounds =
        try {
            block()
        } catch (_: Exception) {
            SnapshotBounds(0, 0, 0, 0)
        }
}

internal class AccessibilitySnapshotNode(private val node: AccessibilityNodeInfo) : SnapshotNode {
    override val viewId: String? get() = node.viewIdResourceName
    override val className: String? get() = node.className?.toString()
    override val packageName: String? get() = node.packageName?.toString()
    override val text: String? get() = node.text?.toString()
    override val contentDesc: String? get() = node.contentDescription?.toString()
    override val hintText: String?
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()
        } else {
            null
        }
    override val bounds: SnapshotBounds
        get() {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            return SnapshotBounds(rect.left, rect.top, rect.right, rect.bottom)
        }
    override val isClickable: Boolean get() = node.isClickable
    override val isLongClickable: Boolean get() = node.isLongClickable
    override val isEditable: Boolean get() = node.isEditable
    override val isScrollable: Boolean get() = node.isScrollable
    override val isFocusable: Boolean get() = node.isFocusable
    override val isFocused: Boolean get() = node.isFocused
    override val isCheckable: Boolean get() = node.isCheckable
    @Suppress("DEPRECATION")
    override val isChecked: Boolean get() = node.isChecked
    override val isSelected: Boolean get() = node.isSelected
    override val isEnabled: Boolean get() = node.isEnabled
    override val isVisible: Boolean get() = node.isVisibleToUser
    override val isPassword: Boolean get() = node.isPassword
    override val actions: List<Int> get() = node.actionList.map { it.id }
    override val childCount: Int get() = node.childCount

    override fun getChild(index: Int): SnapshotNode? =
        node.getChild(index)?.let(::AccessibilitySnapshotNode)

    override fun refresh(): Boolean = node.refresh()

    override fun performAction(actionId: Int, args: Map<String, Any?>?): Boolean {
        val bundle = args?.takeIf { it.isNotEmpty() }?.let { map ->
            Bundle().apply {
                for ((key, value) in map) {
                    when (value) {
                        is Boolean -> putBoolean(key, value)
                        is Int -> putInt(key, value)
                        is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) {
                            putInt(key, value.toInt())
                        } else {
                            putLong(key, value)
                        }
                        is Float -> putFloat(key, value)
                        is Double -> putDouble(key, value)
                        is String -> putCharSequence(key, value)
                    }
                }
            }
        }
        return node.performAction(actionId, bundle)
    }

    @Suppress("DEPRECATION")
    override fun recycle() {
        try {
            node.recycle()
        } catch (_: Exception) {
        }
    }
}
