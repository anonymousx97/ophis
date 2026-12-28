package com.anonymousx97.ophis.mem

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.anonymousx97.ophis.OphisApp
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Non-exported ContentProvider serving RAM-held [MemStore] entries via [openPipeHelper].
 * Supports `grantUriPermissions="true"`, `getType`, and `DISPLAY_NAME`/`SIZE` queries.
 * Does NOT delete entries on first read.
 */
class InMemoryFileProvider : ContentProvider() {

    private fun store(): MemStore? =
        (context?.applicationContext as? OphisApp)?.memStore

    private fun extractMemId(uri: Uri?): String? {
        val segments = uri?.pathSegments ?: return null
        if (segments.size != 1) return null
        val id = segments[0]
        return id.takeIf { MemStore.isValidId(it) }
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? {
        val id = extractMemId(uri) ?: return null
        return store()?.get(id)?.mimeType
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cols = projection?.takeIf { it.isNotEmpty() }
            ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val id = extractMemId(uri) ?: return cursor
        val entry = store()?.get(id) ?: return cursor
        val row = Array<Any?>(cols.size) { idx ->
            when (cols[idx]) {
                OpenableColumns.DISPLAY_NAME -> entry.displayName
                OpenableColumns.SIZE -> entry.sizeBytes
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw SecurityException("Read-only provider")
        }
        val id = extractMemId(uri) ?: throw FileNotFoundException("Invalid memory handle")
        val entry = store()?.get(id) ?: throw FileNotFoundException("Memory entry missing or expired")
        return openPipeHelper(
            uri,
            entry.mimeType,
            null,
            entry.bytes
        ) { output, _, _, _, data ->
            if (data == null) return@openPipeHelper
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(output).use { stream ->
                    stream.write(data)
                    stream.flush()
                }
            } catch (_: IOException) {
                // Reader closed the pipe early; ignore.
            }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
