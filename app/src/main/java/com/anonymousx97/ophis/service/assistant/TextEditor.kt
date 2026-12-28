package com.anonymousx97.ophis.service.assistant

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.PersistableBundle
import android.view.accessibility.AccessibilityNodeInfo
import com.anonymousx97.ophis.manager.LogBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor

/** Writes plain text to the system clipboard, marking it `IS_SENSITIVE` on API 33+ when requested. */
internal fun setClipboardText(
    context: Context,
    label: String,
    text: String,
    sensitive: Boolean = false
): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    val clip = ClipData.newPlainText(label, text)
    if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    clipboard.setPrimaryClip(clip)
    return true
}

/**
 * Owns accessibility text replacement (`ACTION_SET_TEXT` + clipboard-paste fallback),
 * deferred clipboard restore, single-level undo state, and IME re-commit verification.
 */
internal class TextEditor(
    private val service: AccessibilityService,
    private val handler: Handler,
    private val nodes: NodeInputHelper,
    private val isAllowedForNode: (AccessibilityNodeInfo, builtInId: String?, moduleId: String?) -> Boolean
) {
    // Intentionally single-level undo (toggle between current and previous text).
    @Volatile
    var lastOriginalText: String? = null

    @Volatile
    var lastUndoSourceId: String? = null

    @Volatile
    var lastCopiedText: String? = null

    @Volatile
    private var lastReplacedText: String? = null

    @Volatile
    private var lastReplacedAt = 0L

    @Volatile
    private var lastReplacedSource: AccessibilityNodeInfo? = null

    private var verifyRunnable: Runnable? = null
    private var pendingClipRestore: Triple<ClipboardManager, ClipData?, String>? = null
    private var clipRestoreRunnable: Runnable? = null

    fun recordUndo(previousText: String, sourceId: String) {
        lastOriginalText = previousText
        lastUndoSourceId = sourceId
    }

    fun shouldSkipEcho(text: String): Boolean {
        val replaced = lastReplacedText ?: return false
        return text == replaced && System.currentTimeMillis() - lastReplacedAt < 1_000L
    }

    fun clearEchoOnEmpty(source: AccessibilityNodeInfo) {
        verifyRunnable?.let { handler.removeCallbacks(it) }
        lastReplacedText = null
        val prev = lastReplacedSource
        lastReplacedSource = null
        if (prev != null && prev !== source) {
            prev.safeRecycle()
        }
    }

    fun cancelPendingTextVerification() {
        verifyRunnable?.let { handler.removeCallbacks(it) }
        verifyRunnable = null
        lastReplacedSource?.safeRecycle()
        lastReplacedSource = null
    }

    fun resetVerificationState() {
        verifyRunnable?.let { handler.removeCallbacks(it) }
        verifyRunnable = null
        lastReplacedText = null
        lastReplacedAt = 0L
        lastReplacedSource?.safeRecycle()
        lastReplacedSource = null
    }

    fun recycleIfUnowned(source: AccessibilityNodeInfo) {
        if (lastReplacedSource !== source) {
            source.safeRecycle()
        }
    }

    fun cancelPendingClipRestore() {
        clipRestoreRunnable?.let { handler.removeCallbacks(it) }
        clipRestoreRunnable = null
        pendingClipRestore = null
    }

    fun flushPendingClipRestore(executor: Executor? = null) {
        clipRestoreRunnable?.let { handler.removeCallbacks(it) }
        clipRestoreRunnable = null
        val pending = pendingClipRestore ?: return
        pendingClipRestore = null
        if (executor != null) {
            executor.execute { restoreClipboard(pending.first, pending.second, pending.third) }
        } else {
            restoreClipboard(pending.first, pending.second, pending.third)
        }
    }

    suspend fun pasteFromSystemClipboard(
        source: AccessibilityNodeInfo,
        keepPrefix: String,
        builtInId: String? = null,
        moduleId: String? = null
    ): String? = withContext(Dispatchers.IO) {
        if (!source.refresh() || !isAllowedForNode(source, builtInId, moduleId)) return@withContext null
        if (source.actionList.none { it.id == AccessibilityNodeInfo.ACTION_PASTE }) return@withContext null
        if (!setFieldText(source, keepPrefix, builtInId, moduleId)) return@withContext null
        delay(50)
        if (!source.refresh() || !isAllowedForNode(source, builtInId, moduleId)) return@withContext null
        if (nodes.effectiveInputText(source) != keepPrefix) return@withContext null

        val caret = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, keepPrefix.length)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, keepPrefix.length)
        }
        source.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, caret)
        if (!source.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return@withContext null

        delay(100)
        if (!source.refresh() || !isAllowedForNode(source, builtInId, moduleId)) return@withContext null
        val after = nodes.effectiveInputText(source)
        if (after == keepPrefix || !after.startsWith(keepPrefix)) return@withContext null
        scheduleTextVerification(source, after, builtInId, moduleId)
        after
    }

    suspend fun replaceText(
        source: AccessibilityNodeInfo,
        newText: String,
        callerOwnsClipboard: Boolean = false,
        builtInId: String? = null,
        logCtx: String? = null,
        moduleId: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val refreshed1 = source.refresh()
        val allowed1 = refreshed1 && isAllowedForNode(source, builtInId, moduleId)
        if (!allowed1) {
            logCtx?.let { LogBuffer.log("Replace", "ctx=$it refresh1=$refreshed1 allowed1=false") }
            return@withContext false
        }
        nodes.rememberNodeHint(source)
        val bundle = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        }
        val success = source.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)

        if (success) {
            delay(100)
            if (!source.refresh() || !isAllowedForNode(source, builtInId, moduleId)) {
                logCtx?.let { LogBuffer.log("Replace", "ctx=$it setText=true verify100=stale") }
                return@withContext false
            }
            val rawCurrentText = source.text?.toString()
            val currentText = nodes.effectiveInputText(source)
            if (rawCurrentText == newText || currentText == newText) {
                scheduleTextVerification(source, newText, builtInId, moduleId)
                return@withContext true
            }
            delay(400)
            if (!source.refresh() || !isAllowedForNode(source, builtInId, moduleId)) {
                logCtx?.let { LogBuffer.log("Replace", "ctx=$it setText=true verify400=stale") }
                return@withContext false
            }
            val rawSettledText = source.text?.toString()
            val settledText = nodes.effectiveInputText(source)
            if (rawSettledText == newText || settledText == newText) {
                scheduleTextVerification(source, newText, builtInId, moduleId)
                return@withContext true
            }
            logCtx?.let {
                val hint = nodes.nodeHint(source)
                val cachedHint = if (hint.isNullOrEmpty()) nodes.cachedNodeHint(source) else null
                LogBuffer.log(
                    "Replace",
                    "ctx=$it setText=true wantLen=${newText.length} len100=${currentText.length} len400=${settledText.length} showHint=${nodes.isShowingHint(source)} hintLen=${hint?.length ?: -1} cacheLen=${cachedHint?.length ?: -1} rawEqHint=${hint != null && rawSettledText == hint}"
                )
            }
        }

        if (!source.refresh() || !isAllowedForNode(source, builtInId, moduleId) || source.text == null) {
            logCtx?.let { LogBuffer.log("Replace", "ctx=$it setText=$success paste=skipped") }
            return@withContext false
        }
        if (newText.isEmpty() && nodes.effectiveInputText(source).isEmpty()) {
            logCtx?.let { LogBuffer.log("Replace", "ctx=$it setText=$success alreadyEmpty=true") }
            return@withContext true
        }

        val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val oldClip = clipboard.primaryClip
        setClipboardText(service, "SwiftSlate Result", newText, sensitive = true)

        if (!source.refresh() || !isAllowedForNode(source, builtInId, moduleId) || source.text == null) {
            if (!callerOwnsClipboard) restoreClipboard(clipboard, oldClip, newText)
            logCtx?.let { LogBuffer.log("Replace", "ctx=$it setText=$success paste=aborted") }
            return@withContext false
        }
        val selectAllArgs = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, source.text?.length ?: 0)
        }
        val selected = source.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selectAllArgs)
        val pasted = source.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        logCtx?.let {
            LogBuffer.log("Replace", "ctx=$it setText=$success select=$selected paste=$pasted wantLen=${newText.length}")
        }

        scheduleTextVerification(source, newText, builtInId, moduleId)

        if (!callerOwnsClipboard) {
            clipRestoreRunnable?.let { handler.removeCallbacks(it) }
            val currentPending = Triple(clipboard, oldClip, newText)
            pendingClipRestore = currentPending
            val runnable = Runnable {
                try {
                    restoreClipboard(clipboard, oldClip, newText)
                } catch (_: Exception) {
                } finally {
                    if (pendingClipRestore === currentPending) {
                        pendingClipRestore = null
                        clipRestoreRunnable = null
                    }
                }
            }
            clipRestoreRunnable = runnable
            handler.postDelayed(runnable, 500)
        }
        pasted
    }

    private fun restoreClipboard(clipboard: ClipboardManager, oldClip: ClipData?, ourText: String) {
        try {
            val current = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
            if (current != null && current != ourText) return
            val recovered = oldClip ?: lastCopiedText?.let { ClipData.newPlainText("SwiftSlate", it) }
            clipboard.setPrimaryClip(recovered ?: ClipData.newPlainText("", ""))
        } catch (_: Exception) {
        }
    }

    private fun scheduleTextVerification(
        source: AccessibilityNodeInfo,
        expectedText: String,
        builtInId: String? = null,
        moduleId: String? = null
    ) {
        lastReplacedText = expectedText
        lastReplacedAt = System.currentTimeMillis()
        val prev = lastReplacedSource
        if (prev != null && prev !== source) prev.safeRecycle()
        lastReplacedSource = source
        verifyRunnable?.let { handler.removeCallbacks(it) }
        val capturedSource = source
        val runnable = Runnable {
            try {
                if (!capturedSource.refresh() || !isAllowedForNode(capturedSource, builtInId, moduleId)) return@Runnable
                val currentText = nodes.effectiveInputText(capturedSource)
                val isImeClobber = currentText.isNotEmpty() && expectedText.startsWith(currentText)
                if (isImeClobber && currentText != expectedText && currentText.length < expectedText.length) {
                    val bundle = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, expectedText)
                    }
                    capturedSource.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
                }
            } catch (_: Exception) {
            } finally {
                if (lastReplacedSource === capturedSource) {
                    lastReplacedText = null
                    capturedSource.safeRecycle()
                    lastReplacedSource = null
                }
            }
        }
        verifyRunnable = runnable
        if (!handler.postDelayed(runnable, 300)) {
            lastReplacedText = null
            lastReplacedAt = 0L
            lastReplacedSource = null
        }
    }

    private fun setFieldText(
        source: AccessibilityNodeInfo,
        text: String,
        builtInId: String? = null,
        moduleId: String? = null
    ): Boolean {
        if (!source.refresh() || !isAllowedForNode(source, builtInId, moduleId)) return false
        val bundle = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return source.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
    }
}
