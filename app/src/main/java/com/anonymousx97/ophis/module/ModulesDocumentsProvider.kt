package com.anonymousx97.ophis.module

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.py.PythonHost
import java.io.File
import java.io.FileNotFoundException

/**
 * Termux-style SAF [DocumentsProvider] exposing strictly `filesDir/python/` so SAF-capable
 * file managers and editors can browse and edit Python plugins, built-ins, adapters, and SDK
 * without root.
 *
 * Protected by `android.permission.MANAGE_DOCUMENTS` (only the system DocumentsUI/SAF can bind)
 * and canonical path confinement that blocks traversal and protects structural directories.
 */
class ModulesDocumentsProvider : DocumentsProvider() {

    companion object {
        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY,
            Root.COLUMN_ICON,
            Root.COLUMN_FLAGS,
            Root.COLUMN_MIME_TYPES
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED
        )

        internal fun isSafeSingleSegment(name: String, isRootChild: Boolean): Boolean {
            if (name.isEmpty() || name.length > 120) return false
            if (name == "." || name == "..") return false
            if (name.contains('/') || name.contains('\\') || name.contains('\u0000')) return false
            if (name.any { it.code < 0x20 }) return false
            if (isRootChild && isHiddenStagingName(name)) return false
            return true
        }

        private val STRUCTURAL_DIRS = PythonHost.STRUCTURAL_DIRS.toSet()

        private fun isHiddenStagingName(name: String): Boolean =
            name.startsWith(".tmp-") || name.startsWith(".old-") || name == "__pycache__"

        private fun normalizeRelativePath(raw: String): String? {
            if (raw.isEmpty() || raw.length > 512) return null
            if (raw.contains('\\') || raw.contains('\u0000')) return null
            if (raw.startsWith("/")) return null
            val trimmed = raw.trimEnd('/')
            if (trimmed.isEmpty()) return null
            val parts = trimmed.split('/')
            for (part in parts) {
                if (part.isEmpty() || part == "." || part == "..") return null
                if (part.any { it.code < 0x20 }) return null
            }
            return parts.joinToString("/")
        }
    }

    private lateinit var baseDir: File
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        baseDir = File((ctx.applicationContext ?: ctx).filesDir, PythonHost.ROOT_DIR_NAME)
        if (!baseDir.exists()) {
            baseDir.mkdirs()
        }
        PythonHost.STRUCTURAL_DIRS.forEach { name ->
            val dir = File(baseDir, name)
            if (!dir.exists()) dir.mkdirs()
        }
        return true
    }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val ctx = providerContext()
        val rootId = rootDocId()
        val cols = projection ?: DEFAULT_ROOT_PROJECTION
        val result = MatrixCursor(cols)
        val row = result.newRow()
        val flags = Root.FLAG_LOCAL_ONLY or
            Root.FLAG_SUPPORTS_CREATE or
            Root.FLAG_SUPPORTS_IS_CHILD
        for (col in cols) {
            when (col) {
                Root.COLUMN_ROOT_ID -> row.add(col, rootId)
                Root.COLUMN_DOCUMENT_ID -> row.add(col, rootId)
                Root.COLUMN_TITLE -> row.add(col, ctx.getString(R.string.app_name))
                Root.COLUMN_SUMMARY -> row.add(col, ctx.getString(R.string.modules_documents_summary))
                Root.COLUMN_ICON -> row.add(col, R.mipmap.ic_launcher)
                Root.COLUMN_FLAGS -> row.add(col, flags)
                Root.COLUMN_MIME_TYPES -> row.add(col, "*/*")
                else -> row.add(col, null)
            }
        }
        return result
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val file = resolveExistingFile(documentId)
        val cols = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val result = MatrixCursor(cols)
        includeFile(result, cols, docIdForFile(file), file)
        return result
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val parent = resolveExistingFile(parentDocumentId)
        if (!parent.isDirectory) {
            throw FileNotFoundException("Not a directory: $parentDocumentId")
        }
        val rootId = rootDocId()
        val parentId = docIdForFile(parent)
        val cols = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val result = MatrixCursor(cols)
        val isRoot = parentId == rootId
        val children = parent.listFiles().orEmpty()
            .filter { !(isRoot && isHiddenStagingName(it.name)) }
            .filter { safeConfined(it) }
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })

        for (child in children) {
            includeFile(result, cols, docIdForFile(child), child)
        }
        val ctx = providerContext()
        result.setNotificationUri(
            ctx.contentResolver,
            DocumentsContract.buildChildDocumentsUri(authority(ctx), parentId)
        )
        return result
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val file = resolveExistingFile(documentId)
        if (file.isDirectory) {
            throw FileNotFoundException("Cannot open directory: $documentId")
        }
        val accessMode = ParcelFileDescriptor.parseMode(mode)
        val isWrite = mode.contains('w')
        return if (isWrite) {
            val parentId = parentDocumentId(documentId)
            ParcelFileDescriptor.open(file, accessMode, mainHandler) {
                notifyModulesChanged(parentId)
            }
        } else {
            ParcelFileDescriptor.open(file, accessMode)
        }
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String
    ): String {
        val parent = resolveExistingFile(parentDocumentId)
        if (!parent.isDirectory) {
            throw FileNotFoundException("Parent is not a directory: $parentDocumentId")
        }
        val parentId = docIdForFile(parent)
        val isRoot = parentId == rootDocId()
        if (!isSafeSingleSegment(displayName, isRootChild = isRoot)) {
            throw FileNotFoundException("Invalid file name: $displayName")
        }
        val child = File(parent, displayName)
        if (!safeConfined(child)) {
            throw FileNotFoundException("Path escapes modules directory")
        }
        if (child.exists()) {
            throw FileNotFoundException("File already exists: $displayName")
        }
        val created = try {
            if (mimeType == Document.MIME_TYPE_DIR) {
                child.mkdir()
            } else {
                child.createNewFile()
            }
        } catch (_: Exception) {
            false
        }
        if (!created) {
            throw FileNotFoundException("Could not create: $displayName")
        }
        notifyModulesChanged(parentId)
        return docIdForFile(child)
    }

    override fun deleteDocument(documentId: String) {
        val target = resolveExistingFile(documentId)
        if (docIdForFile(target) == rootDocId()) {
            throw FileNotFoundException("Cannot delete python root")
        }
        if (isProtectedStructuralDir(target)) {
            throw FileNotFoundException("Cannot delete structural directory: ${target.name}")
        }
        val parentId = parentDocumentId(documentId)
        val deleted = if (target.isDirectory) target.deleteRecursively() else target.delete()
        if (!deleted) {
            throw FileNotFoundException("Could not delete: $documentId")
        }
        notifyModulesChanged(parentId)
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val src = resolveExistingFile(documentId)
        if (docIdForFile(src) == rootDocId()) {
            throw FileNotFoundException("Cannot rename python root")
        }
        if (isProtectedStructuralDir(src)) {
            throw FileNotFoundException("Cannot rename structural directory: ${src.name}")
        }
        val parentId = parentDocumentId(documentId)
        val isRoot = parentId == rootDocId()
        if (!isSafeSingleSegment(displayName, isRootChild = isRoot)) {
            throw FileNotFoundException("Invalid file name: $displayName")
        }
        val parent = src.parentFile ?: throw FileNotFoundException("Missing parent directory")
        val dst = File(parent, displayName)
        if (!safeConfined(dst)) {
            throw FileNotFoundException("Path escapes modules directory")
        }
        if (dst.exists()) {
            throw FileNotFoundException("Target already exists: $displayName")
        }
        if (!src.renameTo(dst)) {
            throw FileNotFoundException("Could not rename: $documentId")
        }
        notifyModulesChanged(parentId)
        return docIdForFile(dst)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        return try {
            val parent = resolveExistingFile(parentDocumentId)
            if (!parent.isDirectory) return false
            val child = resolveFile(documentId)
            ModuleLimits.isPathConfined(parent, child)
        } catch (_: Exception) {
            false
        }
    }

    override fun getDocumentType(documentId: String): String {
        val file = resolveExistingFile(documentId)
        return mimeTypeFor(file)
    }

    private fun includeFile(
        cursor: MatrixCursor,
        cols: Array<out String>,
        documentId: String,
        file: File
    ) {
        val ctx = providerContext()
        val isRoot = documentId == rootDocId()
        val isDir = file.isDirectory
        val isProtected = isProtectedStructuralDir(file)
        val flags = when {
            isRoot || isProtected -> Document.FLAG_DIR_SUPPORTS_CREATE
            isDir -> Document.FLAG_DIR_SUPPORTS_CREATE or
                Document.FLAG_SUPPORTS_DELETE or
                Document.FLAG_SUPPORTS_RENAME
            else -> Document.FLAG_SUPPORTS_WRITE or
                Document.FLAG_SUPPORTS_DELETE or
                Document.FLAG_SUPPORTS_RENAME
        }
        val name = if (isRoot) ctx.getString(R.string.modules_documents_root_name) else file.name
        val row = cursor.newRow()
        for (col in cols) {
            when (col) {
                Document.COLUMN_DOCUMENT_ID -> row.add(col, documentId)
                Document.COLUMN_DISPLAY_NAME -> row.add(col, name)
                Document.COLUMN_MIME_TYPE -> row.add(col, mimeTypeFor(file))
                Document.COLUMN_FLAGS -> row.add(col, flags)
                Document.COLUMN_SIZE -> row.add(col, if (isDir) 0L else file.length())
                Document.COLUMN_LAST_MODIFIED -> row.add(col, file.lastModified())
                else -> row.add(col, null)
            }
        }
    }

    private fun resolveExistingFile(documentId: String): File {
        val file = resolveFile(documentId)
        if (!file.exists()) {
            throw FileNotFoundException("Missing document: $documentId")
        }
        return file
    }

    private fun resolveFile(documentId: String): File {
        ensureBaseDir()
        if (documentId.isEmpty() || documentId.contains('\u0000') || documentId.contains('\\')) {
            throw FileNotFoundException("Invalid document path: $documentId")
        }
        val root = baseDir.canonicalFile
        val rootPath = root.path
        if (documentId == rootPath) return root
        val prefix = rootPath + File.separator
        if (!documentId.startsWith(prefix)) {
            throw FileNotFoundException("Invalid document path: $documentId")
        }
        val rel = documentId.removePrefix(prefix)
        val norm = normalizeRelativePath(rel)
            ?: throw FileNotFoundException("Invalid document path: $documentId")
        val firstSegment = norm.substringBefore('/')
        if (isHiddenStagingName(firstSegment)) {
            throw FileNotFoundException("Restricted path: $documentId")
        }
        val target = File(root, norm)
        if (!safeConfined(target)) {
            throw FileNotFoundException("Path escapes modules directory: $documentId")
        }
        return target
    }

    private fun rootDocId(): String {
        ensureBaseDir()
        return baseDir.canonicalFile.path
    }

    private fun docIdForFile(file: File): String = file.canonicalFile.path

    private fun safeConfined(target: File): Boolean = try {
        ModuleLimits.isPathConfined(baseDir, target)
    } catch (_: Exception) {
        false
    }

    private fun isProtectedStructuralDir(file: File): Boolean {
        if (!file.isDirectory) return false
        val root = baseDir.canonicalFile
        return file.parentFile?.canonicalFile == root && file.name in STRUCTURAL_DIRS
    }

    private fun ensureBaseDir() {
        if (!::baseDir.isInitialized) {
            val ctx = providerContext()
            baseDir = File((ctx.applicationContext ?: ctx).filesDir, PythonHost.ROOT_DIR_NAME)
        }
        if (!baseDir.exists()) {
            baseDir.mkdirs()
        }
    }

    private fun parentDocumentId(documentId: String): String {
        val rootId = rootDocId()
        val parent = resolveFile(documentId).parentFile ?: return rootId
        val parentPath = parent.canonicalFile.path
        return if (parentPath == rootId || !parentPath.startsWith(rootId + File.separator)) {
            rootId
        } else {
            parentPath
        }
    }

    private fun mimeTypeFor(file: File): String {
        if (file.isDirectory) return Document.MIME_TYPE_DIR
        val ext = file.extension.lowercase()
        return when (ext) {
            // Expose Python scripts as text/plain so standard Android text editors open them directly.
            "py" -> "text/plain"
            "json" -> "application/json"
            "txt", "md" -> "text/plain"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: "application/octet-stream"
        }
    }

    private fun notifyModulesChanged(parentDocId: String) {
        val ctx = context ?: return
        try {
            ctx.contentResolver.notifyChange(
                DocumentsContract.buildChildDocumentsUri(authority(ctx), parentDocId),
                null,
                0
            )
        } catch (_: Exception) {
        }
        try {
            ModuleOverridesStore(ctx).bumpRevision()
        } catch (_: Exception) {
        }
    }

    private fun authority(ctx: Context): String = "${ctx.packageName}.documents"

    private fun providerContext(): Context =
        context ?: throw IllegalStateException("Provider context unavailable")
}
