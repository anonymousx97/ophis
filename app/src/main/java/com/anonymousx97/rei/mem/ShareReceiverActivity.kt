package com.anonymousx97.rei.mem

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.LogBuffer
import com.anonymousx97.rei.module.EffectiveModuleConfig
import com.anonymousx97.rei.service.overlay.ActionDrawerOverlay
import com.anonymousx97.rei.service.overlay.DrawerAction
import com.anonymousx97.rei.ui.modules.queryDisplayName as queryUriDisplayName
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Trampoline receiver activity for `ACTION_SEND` (any MIME type).
 * Streams bounded bytes directly into RAM ([MemStore]) with zero writes to `cacheDir`,
 * emits a [BotEvent] on [BotEventBus], and opens a bottom overlay drawer listing matching
 * `SHARE_MIME` plugins (`@s.on_share`) so the user never leaves their current app.
 */
class ShareReceiverActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shouldFinish = handleShareIntent(intent)
        if (shouldFinish) finish()
    }

    private fun handleShareIntent(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_SEND) return true
        val app = applicationContext as? ReiApp ?: return true
        if (app.securityGuard.isPaused()) {
            Toast.makeText(this, R.string.toast_session_paused, Toast.LENGTH_SHORT).show()
            return true
        }
        val rawMime = intent.type?.trim()?.lowercase().orEmpty().ifEmpty { "application/octet-stream" }
        val streamUri = readStreamUri(intent) ?: run {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show()
            return true
        }
        val resolvedMime = contentResolver.getType(streamUri)?.trim()?.lowercase()
            ?.takeIf { it.contains("/") }
            ?: rawMime
        val displayName = queryDisplayName(streamUri) ?: defaultNameForMime(resolvedMime)
        val maxGlobalBytes = app.ramPolicy.getMaxRamBytes()
        val maxItemBytes = minOf(MemStore.MAX_ITEM_BYTES.toLong(), maxGlobalBytes).toInt()
        if (maxItemBytes <= 0) {
            Toast.makeText(this, R.string.share_too_large, Toast.LENGTH_SHORT).show()
            return true
        }

        val bytes = try {
            contentResolver.openInputStream(streamUri)?.use { input ->
                readStreamBoundedBytes(input, maxItemBytes)
            }
        } catch (e: Exception) {
            LogBuffer.log("Share", "read failed (${e.javaClass.simpleName})")
            null
        }
        if (bytes == null) {
            if (resolvedMime.startsWith("audio/") && emitLargeAudioUri(streamUri, resolvedMime, displayName)) {
                return true
            }
            Toast.makeText(this, R.string.share_too_large, Toast.LENGTH_SHORT).show()
            return true
        }
        if (bytes.isEmpty()) {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show()
            return true
        }

        val memId = app.memStore.put(
            bytes = bytes,
            mimeType = resolvedMime,
            displayName = displayName,
            moduleId = null,
            ttlMs = MemStore.DEFAULT_TTL_MS,
            maxGlobalBytes = maxGlobalBytes,
            currentExternalGlobalBytes = app.currentNonMemRamBytes()
        )
        if (memId == null) {
            Toast.makeText(this, R.string.share_too_large, Toast.LENGTH_SHORT).show()
            return true
        }

        val event = BotEvent(
            type = BotEventBus.EVENT_SHARE_RECEIVED,
            memId = memId,
            mimeType = resolvedMime,
            displayName = displayName,
            sizeBytes = bytes.size.toLong(),
            timestampMs = System.currentTimeMillis()
        )
        val matching = app.moduleRuntime.findShareHandlers(resolvedMime)
        if (matching.isEmpty()) {
            BotEventBus.emit(event)
            Toast.makeText(this, R.string.share_received, Toast.LENGTH_SHORT).show()
            return true
        }
        return showShareDrawerOrDialog(app, event, matching)
    }

    private fun showShareDrawerOrDialog(
        app: ReiApp,
        event: BotEvent,
        plugins: List<EffectiveModuleConfig>
    ): Boolean {
        val subtitle = "${event.mimeType} · ${event.sizeBytes} bytes"
        val actions = buildList {
            for (plugin in plugins) {
                add(
                    DrawerAction("Send to ${plugin.name}", primary = size == 0) {
                        dispatchShareToPlugin(app, plugin.id, event)
                    }
                )
            }
            add(
                DrawerAction("Save to RAM only", primary = false) {
                    BotEventBus.emit(event)
                    Toast.makeText(app, R.string.share_received, Toast.LENGTH_SHORT).show()
                }
            )
        }
        if (ActionDrawerOverlay.show(app, event.displayName, subtitle, actions)) {
            return true
        }
        val labels = plugins.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(event.displayName)
            .setItems(labels) { _, idx ->
                dispatchShareToPlugin(app, plugins[idx].id, event)
                finish()
            }
            .setNeutralButton("Save to RAM") { _, _ ->
                BotEventBus.emit(event)
                Toast.makeText(app, R.string.share_received, Toast.LENGTH_SHORT).show()
                finish()
            }
            .setNegativeButton("Cancel") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
        return false
    }

    private fun dispatchShareToPlugin(app: ReiApp, moduleId: String, event: BotEvent) {
        val payload = JSONObject()
            .put("mem_id", event.memId)
            .put("mime_type", event.mimeType)
            .put("display_name", event.displayName)
            .put("size_bytes", event.sizeBytes)
            .apply { event.contentUri?.let { put("content_uri", it) } }
            .toString()
        val mainHandler = Handler(Looper.getMainLooper())
        app.backendExecutor.execute {
            val raw = app.pythonHost.dispatchShare(moduleId, payload)
            val message = try {
                val obj = raw?.let(::JSONObject)
                when {
                    obj == null -> "Share failed ($moduleId)"
                    obj.optBoolean("ok", false) ->
                        (if (!obj.isNull("returned")) obj.optString("returned", "") else "")
                            .ifBlank { "Processed by $moduleId" }
                    else -> obj.optString("error", obj.optString("code", "Share failed"))
                }
            } catch (_: Exception) {
                "Share failed ($moduleId)"
            }
            mainHandler.post { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun readStreamUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }

    private fun emitLargeAudioUri(uri: Uri, mimeType: String, displayName: String): Boolean {
        val sizeBytes = queryFileSize(uri)
        try {
            grantUriPermission(packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
        val readable = try {
            contentResolver.openInputStream(uri)?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
        if (!readable) return false
        BotEventBus.emit(
            BotEvent(
                type = BotEventBus.EVENT_SHARE_RECEIVED,
                memId = "",
                mimeType = mimeType,
                displayName = displayName,
                sizeBytes = sizeBytes,
                timestampMs = System.currentTimeMillis(),
                contentUri = uri.toString()
            )
        )
        Toast.makeText(this, R.string.share_received_uri, Toast.LENGTH_SHORT).show()
        return true
    }

    private fun queryFileSize(uri: Uri): Long = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L
    } catch (_: Exception) {
        -1L
    }

    private fun queryDisplayName(uri: Uri): String? = queryUriDisplayName(this, uri)

    private fun defaultNameForMime(mime: String): String = when {
        mime.startsWith("audio/") -> "shared_audio"
        mime.startsWith("image/") -> "shared_image"
        mime.startsWith("video/") -> "shared_video"
        mime.startsWith("text/") -> "shared_text"
        else -> "shared_file"
    }
}

internal fun isSupportedMediaMime(mime: String): Boolean =
    mime.startsWith("audio/") || mime.startsWith("image/")

internal fun readStreamBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
    val buffer = ByteArray(8 * 1024)
    val out = ByteArrayOutputStream()
    while (true) {
        val remaining = maxBytes + 1 - out.size()
        val read = input.read(buffer, 0, minOf(buffer.size, remaining))
        if (read == -1) break
        out.write(buffer, 0, read)
        if (out.size() > maxBytes) return null
    }
    return out.toByteArray()
}
