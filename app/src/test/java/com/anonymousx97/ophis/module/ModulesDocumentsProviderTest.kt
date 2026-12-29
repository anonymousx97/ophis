package com.anonymousx97.ophis.module

import android.Manifest
import android.app.Application
import android.content.pm.ProviderInfo
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import androidx.test.core.app.ApplicationProvider
import com.anonymousx97.ophis.py.PythonHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
class ModulesDocumentsProviderTest {

    private lateinit var app: Application
    private lateinit var pythonDir: File
    private lateinit var provider: ModulesDocumentsProvider

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences(ModuleOverridesStore.RUNTIME_PREFS_NAME, 0).edit().clear().commit()
        pythonDir = File(app.filesDir, PythonHost.ROOT_DIR_NAME)
        pythonDir.deleteRecursively()
        pythonDir.mkdirs()

        provider = ModulesDocumentsProvider()
        val info = ProviderInfo().apply {
            authority = "${app.packageName}.documents"
            exported = true
            grantUriPermissions = true
            readPermission = Manifest.permission.MANAGE_DOCUMENTS
            writePermission = Manifest.permission.MANAGE_DOCUMENTS
        }
        provider.attachInfo(app, info)
    }

    @Test
    fun queryRootsExposesPythonRoot() {
        val expectedRootId = pythonDir.canonicalFile.path
        provider.queryRoots(null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(expectedRootId, cursor.getString(cursor.getColumnIndexOrThrow(Root.COLUMN_ROOT_ID)))
            assertEquals(expectedRootId, cursor.getString(cursor.getColumnIndexOrThrow(Root.COLUMN_DOCUMENT_ID)))
            val flags = cursor.getInt(cursor.getColumnIndexOrThrow(Root.COLUMN_FLAGS))
            assertTrue((flags and Root.FLAG_LOCAL_ONLY) != 0)
            assertTrue((flags and Root.FLAG_SUPPORTS_CREATE) != 0)
            assertTrue((flags and Root.FLAG_SUPPORTS_IS_CHILD) != 0)
        }
    }

    @Test
    fun createListRenameDeleteAndHideStagingAndPycacheDirsWork() {
        File(pythonDir, ".tmp-hidden").mkdirs()
        File(pythonDir, ".old-hidden").mkdirs()
        File(pythonDir, "__pycache__").mkdirs()

        val rootId = pythonDir.canonicalFile.path
        val dirId = provider.createDocument(rootId, Document.MIME_TYPE_DIR, "demo_dir")
        assertEquals("$rootId/demo_dir", dirId)
        val fileId = provider.createDocument(dirId, "text/plain", "hello.py")
        assertEquals("$rootId/demo_dir/hello.py", fileId)
        assertEquals("text/plain", provider.getDocumentType(fileId))
        assertTrue(provider.isChildDocument(rootId, fileId))
        assertTrue(provider.isChildDocument(dirId, fileId))

        provider.queryChildDocuments(rootId, null, null as String?).use { cursor ->
            val names = mutableListOf<String>()
            val nameCol = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                names.add(cursor.getString(nameCol))
            }
            val expected = (PythonHost.STRUCTURAL_DIRS + "demo_dir").toSet()
            assertEquals(expected, names.toSet())
            assertEquals(expected.size, names.size)
        }

        val renamedId = provider.renameDocument(fileId, "entry.py")
        assertEquals("$rootId/demo_dir/entry.py", renamedId)
        assertTrue(File(pythonDir, "demo_dir/entry.py").isFile)
        assertFalse(File(pythonDir, "demo_dir/hello.py").exists())

        val revBeforeDelete = ModuleOverridesStore(app).getRevision()
        provider.deleteDocument(dirId)
        assertFalse(File(pythonDir, "demo_dir").exists())
        assertTrue(ModuleOverridesStore(app).getRevision() > revBeforeDelete)
    }

    @Test
    fun blocksDeletingOrRenamingStructuralDirsAndTraversalPaths() {
        val rootId = pythonDir.canonicalFile.path
        for (dirName in PythonHost.STRUCTURAL_DIRS) {
            val dir = File(pythonDir, dirName).apply { mkdirs() }
            val docId = dir.canonicalFile.path
            try {
                provider.deleteDocument(docId)
                fail("Expected structural dir deletion to fail for $dirName")
            } catch (_: FileNotFoundException) {
            }
            try {
                provider.renameDocument(docId, "renamed_$dirName")
                fail("Expected structural dir rename to fail for $dirName")
            } catch (_: FileNotFoundException) {
            }
        }

        val badIds = listOf(
            "",
            "../secret",
            "$rootId/../secret",
            "$rootId/demo/../../secret",
            "/etc/passwd",
            "$rootId/a\\b",
            "$rootId/.tmp-123",
            "$rootId/.old-123",
            "$rootId/__pycache__",
            "root/foo"
        )
        for (id in badIds) {
            try {
                provider.queryDocument(id, null)
                fail("Expected FileNotFoundException for $id")
            } catch (_: FileNotFoundException) {
            }
            assertFalse(provider.isChildDocument(rootId, id))
        }

        try {
            provider.deleteDocument(rootId)
            fail("Expected root deletion to fail")
        } catch (_: FileNotFoundException) {
        }
        try {
            provider.renameDocument(rootId, "other")
            fail("Expected root rename to fail")
        } catch (_: FileNotFoundException) {
        }
    }
}
