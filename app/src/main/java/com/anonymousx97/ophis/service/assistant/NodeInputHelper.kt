package com.anonymousx97.ophis.service.assistant

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.anonymousx97.ophis.service.AccessibilityFocusNode
import com.anonymousx97.ophis.service.FocusedEditableFinder
import com.anonymousx97.ophis.service.formatUndoSourceId
import com.anonymousx97.ophis.session.BotSession
import com.anonymousx97.ophis.session.InputSafetyHelper

@Suppress("DEPRECATION")
internal fun AccessibilityNodeInfo.safeRecycle() {
    try {
        recycle()
    } catch (_: Exception) {
    }
}

/**
 * Node discovery, RAM-only placeholder hint caching, and effective input text helpers
 * shared by `AssistantService`, [TextEditor], and session runners.
 */
internal class NodeInputHelper(
    private val service: AccessibilityService,
    private val isModulePackageAllowed: (moduleId: String, pkg: String?) -> Boolean
) {
    companion object {
        private const val TAG = "OphisService"
        private const val MAX_CACHED_HINTS = 32
        private const val MAX_CACHED_HINT_CHARS = 128
        private const val INSERT_ENTRY_NODE_BUDGET = 200
        private const val INSERT_ENTRY_MAX_DEPTH = 16
    }

    // RAM-only cache of non-empty EditText.hintText values keyed by source/view id so empty
    // fields that expose placeholder text in node.text without hintText are still treated as "".
    private val lastInputHints = LinkedHashMap<String, String>()

    fun sourceId(source: AccessibilityNodeInfo): String =
        formatUndoSourceId(source.packageName, source.hashCode())

    fun clearHints() {
        synchronized(lastInputHints) { lastInputHints.clear() }
    }

    fun readActiveWindowPackage(): String? {
        val root = try {
            service.rootInActiveWindow
        } catch (_: Exception) {
            return null
        } ?: return null
        return try {
            root.packageName?.toString()
        } catch (_: Exception) {
            null
        } finally {
            root.safeRecycle()
        }
    }

    /**
     * Best-effort source for text-changed events without one: `findFocus(FOCUS_INPUT)` first,
     * falling back to bounded recursive [FocusedEditableFinder] search.
     */
    fun findFocusedEditableSource(): AccessibilityNodeInfo? {
        val root = try {
            service.rootInActiveWindow
        } catch (e: Exception) {
            Log.w(TAG, "focused-node fallback: root unavailable", e)
            null
        } ?: return null
        try {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused === root) return root
            if (focused != null) {
                root.safeRecycle()
                return focused
            }
            val found = FocusedEditableFinder.find(AccessibilityFocusNode(root)) as? AccessibilityFocusNode
            return found?.node
        } catch (e: Exception) {
            Log.w(TAG, "focused-node fallback failed", e)
            root.safeRecycle()
            return null
        }
    }

    fun findInsertTarget(session: BotSession, fallbackInputViewId: String?): AccessibilityNodeInfo? {
        val focused = findFocusedEditableSource()
        if (focused != null) {
            val allowed = try {
                !focused.isPassword &&
                    focused.isEditable &&
                    isModulePackageAllowed(session.moduleId, focused.packageName?.toString())
            } catch (_: Exception) {
                false
            }
            if (allowed) return focused
            focused.safeRecycle()
        }
        if (fallbackInputViewId.isNullOrBlank()) return null
        return findEditableByViewId(session.originPackage, fallbackInputViewId)
    }

    fun isShowingHint(node: AccessibilityNodeInfo): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && try {
            node.isShowingHintText
        } catch (_: Exception) {
            false
        }

    fun nodeHint(node: AccessibilityNodeInfo): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return try {
            if (node.isPassword) null else node.hintText?.toString()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    fun rememberNodeHint(node: AccessibilityNodeInfo, hint: String? = nodeHint(node)) {
        if (hint.isNullOrEmpty() || hint.length > MAX_CACHED_HINT_CHARS) return
        val sId = try { sourceId(node) } catch (_: Exception) { return }
        val vKey = hintViewKey(node)
        synchronized(lastInputHints) {
            lastInputHints.remove(sId)
            lastInputHints[sId] = hint
            if (vKey != null) {
                lastInputHints.remove(vKey)
                lastInputHints[vKey] = hint
            }
            while (lastInputHints.size > MAX_CACHED_HINTS) {
                val it = lastInputHints.entries.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }
    }

    fun cachedNodeHint(node: AccessibilityNodeInfo): String? {
        val isPwd = try { node.isPassword } catch (_: Exception) { true }
        if (isPwd) return null
        val sId = try { sourceId(node) } catch (_: Exception) { return null }
        val vKey = hintViewKey(node)
        synchronized(lastInputHints) {
            return lastInputHints[sId] ?: vKey?.let { lastInputHints[it] }
        }
    }

    /** Treats placeholder hint text as empty even when apps expose it via `node.text`. */
    fun effectiveInputText(node: AccessibilityNodeInfo): String {
        if (isShowingHint(node)) return ""
        val hint = nodeHint(node)
        if (!hint.isNullOrEmpty()) rememberNodeHint(node, hint)
        val text = try { node.text?.toString().orEmpty() } catch (_: Exception) { "" }
        if (text.isEmpty()) return ""
        val cachedHint = if (hint.isNullOrEmpty()) cachedNodeHint(node) else null
        return InputSafetyHelper.resolveEffectiveInputText(
            text = text,
            showingHint = false,
            nodeHint = hint,
            knownHint = cachedHint
        )
    }

    private fun hintViewKey(node: AccessibilityNodeInfo): String? {
        val pkg = try { node.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
        val viewId = try { node.viewIdResourceName } catch (_: Exception) { null }
        return if (pkg.isNotEmpty() && !viewId.isNullOrBlank()) "$pkg|id|$viewId" else null
    }

    private fun findEditableByViewId(expectedPackage: String, viewId: String): AccessibilityNodeInfo? {
        val root = try {
            service.rootInActiveWindow
        } catch (_: Exception) {
            return null
        } ?: return null
        val rootPkg = try { root.packageName?.toString() } catch (_: Exception) { null }
        if (rootPkg != expectedPackage) {
            root.safeRecycle()
            return null
        }
        var remaining = INSERT_ENTRY_NODE_BUDGET
        fun walk(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            var keep = false
            try {
                if (remaining <= 0 || depth > INSERT_ENTRY_MAX_DEPTH) return null
                remaining--
                if (node.isPassword) return null
                if (node.isEditable && node.isVisibleToUser && node.viewIdResourceName == viewId) {
                    keep = true
                    return node
                }
                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i) ?: continue
                    val found = walk(child, depth + 1)
                    if (found != null) return found
                }
                return null
            } catch (_: Exception) {
                return null
            } finally {
                if (!keep) node.safeRecycle()
            }
        }
        return walk(root, 0)
    }
}
