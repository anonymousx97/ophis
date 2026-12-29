package com.anonymousx97.ophis.service.assistant

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.anonymousx97.ophis.service.PromptStyle
import com.anonymousx97.ophis.service.ScreenBridge
import com.anonymousx97.ophis.service.SnapshotBounds
import com.anonymousx97.ophis.service.SnapshotOptions
import com.anonymousx97.ophis.service.dp

/**
 * Resolves the host app window bounds, floating/multi-window state, and expanded single-row
 * composer bar bounds off the main thread. Reused by `SessionSendOps` and `PythonSessionBridge`.
 */
internal object PromptAnchorResolver {

    @Suppress("DEPRECATION")
    fun resolve(
        service: AccessibilityService,
        screenBridge: ScreenBridge,
        directTarget: AccessibilityNodeInfo?
    ): PromptStyle.PromptAnchor {
        val windowBounds = readActiveWindowBounds(service)
        val (screenW, screenH) = readDisplaySize(service)
        val isFloating = PromptStyle.isFloatingWindow(windowBounds, screenW, screenH)
        val maxRowH = service.dp(PromptStyle.MAX_COMPOSER_ROW_HEIGHT_DP)

        val directExpanded = directTarget?.let { expandNodeToComposer(it, windowBounds, maxRowH) }
        val inputBounds = directExpanded ?: PromptStyle.findInputAnchorInSnapshot(
            entries = screenBridge.snapshot(SnapshotOptions(raw = false))?.nodes,
            windowBounds = windowBounds,
            maxRowHeightPx = maxRowH
        )
        return PromptStyle.PromptAnchor(
            input = inputBounds,
            window = windowBounds,
            isFloating = isFloating
        )
    }

    private fun readActiveWindowBounds(service: AccessibilityService): SnapshotBounds? {
        val root = try {
            service.rootInActiveWindow
        } catch (_: Exception) {
            return null
        } ?: return null
        return try {
            val rect = Rect()
            root.getBoundsInScreen(rect)
            if (rect.right > rect.left && rect.bottom > rect.top) {
                SnapshotBounds(rect.left, rect.top, rect.right, rect.bottom)
            } else null
        } catch (_: Exception) {
            null
        } finally {
            root.safeRecycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun readDisplaySize(service: AccessibilityService): Pair<Int, Int> = try {
        val wm = service.getSystemService(WindowManager::class.java)
        if (wm == null) {
            val dm = service.resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    } catch (_: Exception) {
        val dm = service.resources.displayMetrics
        dm.widthPixels to dm.heightPixels
    }

    /**
     * Widens an inner editable node (e.g. `entry`) upward across up to [PromptStyle.MAX_COMPOSER_PARENT_HOPS]
     * compact single-row parent containers so the prompt matches the full composer bar width.
     * Caller retains ownership of [target].
     */
    private fun expandNodeToComposer(
        target: AccessibilityNodeInfo,
        windowBounds: SnapshotBounds?,
        maxRowHeightPx: Int
    ): SnapshotBounds? {
        val entryRect = Rect()
        val entryBounds = try {
            target.getBoundsInScreen(entryRect)
            if (entryRect.right > entryRect.left && entryRect.bottom > entryRect.top) {
                SnapshotBounds(entryRect.left, entryRect.top, entryRect.right, entryRect.bottom)
            } else return null
        } catch (_: Exception) {
            return null
        }

        var best = entryBounds
        var current: AccessibilityNodeInfo = target
        var ownsCurrent = false
        try {
            for (hop in 0 until PromptStyle.MAX_COMPOSER_PARENT_HOPS) {
                val parent = try {
                    current.parent
                } catch (_: Exception) {
                    null
                } ?: break
                if (ownsCurrent) current.safeRecycle()
                current = parent
                ownsCurrent = true

                val pRect = Rect()
                val pBounds = try {
                    parent.getBoundsInScreen(pRect)
                    if (pRect.right > pRect.left && pRect.bottom > pRect.top) {
                        SnapshotBounds(pRect.left, pRect.top, pRect.right, pRect.bottom)
                    } else null
                } catch (_: Exception) {
                    null
                } ?: break

                if (PromptStyle.shouldExpandComposerParent(entryBounds, pBounds, windowBounds, maxRowHeightPx)) {
                    if ((pBounds.right - pBounds.left) >= (best.right - best.left)) {
                        best = pBounds
                    }
                } else {
                    break
                }
            }
        } finally {
            if (ownsCurrent) current.safeRecycle()
        }
        return best
    }
}
