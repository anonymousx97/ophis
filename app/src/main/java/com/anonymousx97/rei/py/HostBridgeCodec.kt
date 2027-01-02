package com.anonymousx97.rei.py

import com.anonymousx97.rei.manager.LogBuffer
import com.anonymousx97.rei.mem.MemEntryMeta
import com.anonymousx97.rei.service.SnapshotBounds
import com.anonymousx97.rei.service.parseActionArgsObject
import com.anonymousx97.rei.service.parseGestureStrokes
import com.anonymousx97.rei.storage.StorageEntry
import org.json.JSONArray
import org.json.JSONObject

/** Error-code mappers, JSON encoders, and argument parsers shared by [HostBridge]. */
internal object HostBridgeCodec {

    fun mapStorageCode(raw: String?): String = when (raw) {
        "storage permission not granted" -> HostBridge.CODE_STORAGE_PERMISSION
        "path denied", "write restricted to media folders" -> HostBridge.CODE_PATH_DENIED
        "mem entry missing or expired" -> HostBridge.CODE_MEM_NOT_FOUND
        "file exceeds RAM limit", "quota exceeded" -> HostBridge.CODE_QUOTA_EXCEEDED
        else -> HostBridge.CODE_ACTION_FAILED
    }

    fun mapScreenshotCode(raw: String): String = when (raw) {
        HostBridge.CODE_PAUSED -> HostBridge.CODE_PAUSED
        HostBridge.CODE_SERVICE_DISCONNECTED -> HostBridge.CODE_SERVICE_DISCONNECTED
        "disallowed" -> HostBridge.CODE_APP_NOT_ALLOWED
        "quota_exceeded" -> HostBridge.CODE_QUOTA_EXCEEDED
        HostBridge.CODE_MAIN_THREAD -> HostBridge.CODE_MAIN_THREAD
        else -> HostBridge.CODE_SCREENSHOT_ERROR
    }

    fun mapGenericCode(raw: String?): String = when (raw) {
        HostBridge.CODE_PAUSED -> HostBridge.CODE_PAUSED
        HostBridge.CODE_SERVICE_DISCONNECTED -> HostBridge.CODE_SERVICE_DISCONNECTED
        "target app not allowed", "disallowed" -> HostBridge.CODE_APP_NOT_ALLOWED
        "mem entry missing or expired" -> HostBridge.CODE_MEM_NOT_FOUND
        else -> HostBridge.CODE_ACTION_FAILED
    }

    fun encodeMemMeta(meta: MemEntryMeta): JSONObject = JSONObject()
        .put("id", meta.id)
        .put("mime", meta.mimeType)
        .put("name", meta.displayName)
        .put("size", meta.sizeBytes)
        .put("created_at", meta.createdAtMs)
        .put("expires_at", meta.expiresAtMs)

    fun encodeStorageEntry(entry: StorageEntry): JSONObject = JSONObject()
        .put("name", entry.name)
        .put("path", entry.relativePath)
        .put("dir", entry.isDirectory)
        .put("size", entry.sizeBytes)
        .put("mtime", entry.lastModifiedMs)

    fun parseActionArgsJson(argsJson: String?): Map<String, Any?>? {
        if (argsJson.isNullOrBlank()) return null
        return try {
            parseActionArgsObject(JSONObject(argsJson))
        } catch (e: Exception) {
            LogBuffer.log("Bridge", "invalid action args json (${e.javaClass.simpleName})")
            null
        }
    }

    fun parseBoundsJson(boundsJson: String): SnapshotBounds? = try {
        val b = JSONObject(boundsJson)
        val left = b.getInt("left")
        val top = b.getInt("top")
        val right = b.getInt("right")
        val bottom = b.getInt("bottom")
        if (right > left && bottom > top) SnapshotBounds(left, top, right, bottom) else null
    } catch (e: Exception) {
        LogBuffer.log("Bridge", "invalid bounds json (${e.javaClass.simpleName})")
        null
    }

    fun parseGestureJson(strokesJson: String, durationMs: Long) = try {
        parseGestureStrokes(JSONArray(strokesJson), durationMs)
    } catch (_: Exception) {
        null
    }
}
