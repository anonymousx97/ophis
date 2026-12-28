package com.anonymousx97.ophis.mem

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.LogBuffer
import com.anonymousx97.ophis.ui.modules.queryDisplayName as queryUriDisplayName
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Trampoline receiver activity for `ACTION_SEND` (audio and image MIME types).
 * Streams bounded bytes directly into RAM ([MemStore]) with zero writes to `cacheDir`,
 * then emits a [BotEvent] on [BotEventBus].
 */
class ShareReceiverActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleShareIntent(intent)
        finish()
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val app = applicationContext as? OphisApp ?: return
        if (app.securityGuard.isPaused()) {
            Toast.makeText(this, R.string.toast_session_paused, Toast.LENGTH_SHORT).show()
            return
        }
        val rawMime = intent.type?.trim()?.lowercase().orEmpty()
        if (!isSupportedMediaMime(rawMime)) {
            Toast.makeText(this, R.string.share_unsupported_type, Toast.LENGTH_SHORT).show()
            return
        }
        val streamUri = readStreamUri(intent) ?: run {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val resolvedMime = contentResolver.getType(streamUri)?.trim()?.lowercase()
            ?.takeIf { isSupportedMediaMime(it) }
            ?: rawMime
        val displayName = queryDisplayName(streamUri) ?: defaultNameForMime(resolvedMime)
        val maxGlobalBytes = app.ramPolicy.getMaxRamBytes()
        val maxItemBytes = minOf(MemStore.MAX_ITEM_BYTES.toLong(), maxGlobalBytes).toInt()
        if (maxItemBytes <= 0) {
            Toast.makeText(this, R.string.share_too_large, Toast.LENGTH_SHORT).show()
            return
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
                return
            }
            Toast.makeText(this, R.string.share_too_large, Toast.LENGTH_SHORT).show()
            return
        }
        if (bytes.isEmpty()) {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show()
            return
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
            return
        }

        BotEventBus.emit(
            BotEvent(
                type = BotEventBus.EVENT_SHARE_RECEIVED,
                memId = memId,
                mimeType = resolvedMime,
                displayName = displayName,
                sizeBytes = bytes.size.toLong(),
                timestampMs = System.currentTimeMillis()
            )
        )
        Toast.makeText(this, R.string.share_received, Toast.LENGTH_SHORT).show()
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

    private fun defaultNameForMime(mime: String): String =
        if (mime.startsWith("audio/")) "shared_audio" else "shared_image"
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
