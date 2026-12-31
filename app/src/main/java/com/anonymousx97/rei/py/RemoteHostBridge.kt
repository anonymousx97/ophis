package com.anonymousx97.rei.py

import com.anonymousx97.rei.py.PyRpcChannel.Companion.toJsonValue
import org.json.JSONArray

/**
 * Proxy exposed to Python inside the `:python` worker process (`p2`).
 * Mirrors [HostBridge]'s public API exactly and forwards every call over [PyRpcChannel]
 * to the real [HostBridge] living in the main process (`p1`).
 */
class RemoteHostBridge internal constructor(private val channel: PyRpcChannel) {

    @Volatile
    private var pausedCache: Boolean? = null

    fun setPausedCache(paused: Boolean) {
        pausedCache = paused
    }

    private fun callStr(method: String, vararg args: Any?): String {
        val arr = JSONArray()
        for (arg in args) arr.put(toJsonValue(arg))
        val res = channel.call("host", JSONArray().put(method).put(arr))
        if (!res.optBoolean("ok", false)) {
            val code = res.optString("e", "worker_died")
            val mapped = if (code == HostBridge.CODE_PAUSED) HostBridge.CODE_PAUSED else "worker_died"
            return HostBridge.errJson(mapped, code)
        }
        return if (res.isNull("d")) HostBridge.errJson(HostBridge.CODE_ACTION_FAILED, "empty_response")
        else res.optString("d", "")
    }

    private fun callBool(method: String, vararg args: Any?, defaultValue: Boolean = false): Boolean {
        val arr = JSONArray()
        for (arg in args) arr.put(toJsonValue(arg))
        val res = channel.call("host", JSONArray().put(method).put(arr))
        return if (res.optBoolean("ok", false) && !res.isNull("d")) res.optBoolean("d", defaultValue)
        else defaultValue
    }

    private fun callNoWait(method: String, vararg args: Any?) {
        val arr = JSONArray()
        for (arg in args) arr.put(toJsonValue(arg))
        channel.callNoWait("host", JSONArray().put(method).put(arr))
    }

    fun isPaused(): Boolean = pausedCache ?: callBool("isPaused", defaultValue = true)

    fun isContextChanged(sessionId: String): Boolean =
        callBool("isContextChanged", sessionId, defaultValue = true)

    fun isPackageAllowed(moduleId: String?, packageName: String?): Boolean =
        callBool("isPackageAllowed", moduleId, packageName, defaultValue = false)

    fun snapshot(
        ownerId: String,
        moduleId: String?,
        expectedPackage: String?,
        raw: Boolean,
        tree: Boolean,
        maxNodes: Int,
        maxDepth: Int,
        includeRef: Boolean
    ): String = callStr("snapshot", ownerId, moduleId, expectedPackage, raw, tree, maxNodes, maxDepth, includeRef)

    fun nodeAction(
        ownerId: String,
        moduleId: String?,
        ref: Int,
        actionId: Int,
        argsJson: String?,
        adapterMode: Boolean
    ): String = callStr("nodeAction", ownerId, moduleId, ref, actionId, argsJson, adapterMode)

    fun clearRefs(ownerId: String) = callNoWait("clearRefs", ownerId)

    fun globalAction(moduleId: String?, actionId: Int): String =
        callStr("globalAction", moduleId, actionId)

    fun gesture(moduleId: String?, strokesJson: String, durationMs: Long): String =
        callStr("gesture", moduleId, strokesJson, durationMs)

    fun screenshot(moduleId: String?, boundsJson: String?, quality: Int): String =
        callStr("screenshot", moduleId, boundsJson, quality)

    fun dumpScreen(moduleId: String?, ownerId: String?): String =
        callStr("dumpScreen", moduleId, ownerId)

    fun memInfo(memId: String): String = callStr("memInfo", memId)

    fun memList(): String = callStr("memList")

    fun memDelete(memId: String): String = callStr("memDelete", memId)

    fun memShareUri(moduleId: String?, memId: String, targetPackage: String?): String =
        callStr("memShareUri", moduleId, memId, targetPackage)

    fun memShareIntent(moduleId: String?, memId: String, targetPackage: String?, caption: String?): String =
        callStr("memShareIntent", moduleId, memId, targetPackage, caption)

    fun memRenderCard(moduleId: String?, specJson: String): String =
        callStr("memRenderCard", moduleId, specJson)

    fun nowPlaying(moduleId: String?, includeArt: Boolean): String =
        callStr("nowPlaying", moduleId, includeArt)

    fun imeCommitMedia(
        moduleId: String?,
        memId: String,
        mimeType: String,
        targetPackage: String?,
        description: String?
    ): String = callStr("imeCommitMedia", moduleId, memId, mimeType, targetPackage, description)

    fun clipboardSet(moduleId: String?, sessionId: String?, text: String): String =
        callStr("clipboardSet", moduleId, sessionId, text)

    fun clipboardLast(): String = callStr("clipboardLast")

    fun jobsSummary(): String = callStr("jobsSummary")

    fun toast(message: String) = callNoWait("toast", message)

    fun logRecord(tag: String, level: String, message: String, verbose: Boolean, trace: String?) =
        callNoWait("logRecord", tag, level, message, verbose, trace)

    fun storageList(path: String): String = callStr("storageList", path)

    fun storageResolve(path: String): String = callStr("storageResolve", path)

    fun storageReadMem(moduleId: String?, path: String): String =
        callStr("storageReadMem", moduleId, path)

    fun storageWriteMedia(path: String, memId: String): String =
        callStr("storageWriteMedia", path, memId)

    fun ctxIsSameChat(moduleId: String?, sessionId: String): String =
        callStr("ctxIsSameChat", moduleId, sessionId)

    fun ctxInsert(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean
    ): String = callStr("ctxInsert", moduleId, sessionId, text, clearInput, markDone)

    fun ctxSend(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        replyOverrideJson: String?,
        confirm: Boolean = true
    ): String = callStr("ctxSend", moduleId, sessionId, text, clearInput, markDone, replyOverrideJson, confirm)

    fun ctxNotify(
        moduleId: String?,
        sessionId: String,
        text: String,
        clearInput: Boolean,
        markDone: Boolean,
        editId: String?
    ): String = callStr("ctxNotify", moduleId, sessionId, text, clearInput, markDone, editId)

    fun ctxClearInput(moduleId: String?, sessionId: String): String =
        callStr("ctxClearInput", moduleId, sessionId)

    fun ctxSetText(moduleId: String?, sessionId: String, text: String, undoText: String?): String =
        callStr("ctxSetText", moduleId, sessionId, text, undoText)

    fun ctxPaste(moduleId: String?, sessionId: String, keepPrefix: String, undoText: String?): String =
        callStr("ctxPaste", moduleId, sessionId, keepPrefix, undoText)

    fun ctxUndo(moduleId: String?, sessionId: String, currentText: String): String =
        callStr("ctxUndo", moduleId, sessionId, currentText)

    fun ctxFg(moduleId: String?, sessionId: String, precedingText: String): String =
        callStr("ctxFg", moduleId, sessionId, precedingText)

    fun ctxWorking(sessionId: String, label: String) = callNoWait("ctxWorking", sessionId, label)

    fun ctxStopWorking(sessionId: String) = callNoWait("ctxStopWorking", sessionId)

    fun ctxCommitSend(
        ownerId: String,
        moduleId: String?,
        sessionId: String,
        sendRef: Int,
        expectedText: String
    ): String = callStr("ctxCommitSend", ownerId, moduleId, sessionId, sendRef, expectedText)

    fun showDialog(moduleId: String?, specJson: String): String =
        callStr("showDialog", moduleId, specJson)

    fun jobSchedule(moduleId: String?, specJson: String): String =
        callStr("jobSchedule", moduleId, specJson)

    fun jobRunNow(moduleId: String?, taskId: String, argsJson: String, kwargsJson: String): String =
        callStr("jobRunNow", moduleId, taskId, argsJson, kwargsJson)

    fun jobList(): String = callStr("jobList")

    fun jobCancel(jobId: String): String = callStr("jobCancel", jobId)

    fun jobSetPaused(jobId: String, paused: Boolean): String =
        callStr("jobSetPaused", jobId, paused)

    fun deviceControl(moduleId: String?, action: String, argJson: String?): String =
        callStr("deviceControl", moduleId, action, argJson)

    fun envGet(moduleId: String?, key: String): String = callStr("envGet", moduleId, key)

    fun envKeys(moduleId: String?): String = callStr("envKeys", moduleId)

    fun showNotification(moduleId: String?, specJson: String): String =
        callStr("showNotification", moduleId, specJson)

    fun cancelNotification(notifId: Int): String = callStr("cancelNotification", notifId)
}
