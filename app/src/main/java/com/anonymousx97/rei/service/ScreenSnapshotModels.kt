package com.anonymousx97.rei.service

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
