package com.anonymousx97.rei.module

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.CommandManager
import com.anonymousx97.rei.manager.LogBuffer
import com.anonymousx97.rei.mem.readStreamBoundedBytes
import com.anonymousx97.rei.service.overlay.ActionDrawerOverlay
import com.anonymousx97.rei.service.overlay.DrawerAction
import com.anonymousx97.rei.ui.modules.queryDisplayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Handles opening or sharing `.py` files with Rei (`ACTION_VIEW` / `ACTION_SEND`) and shows a
 * bottom overlay drawer (falling back to `AlertDialog`) to import as a **Plugin** or **Task**.
 */
class PyImportActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = extractUri(intent)
        if (uri == null) {
            Toast.makeText(this, "No script file provided", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val app = applicationContext as? ReiApp ?: run {
            finish()
            return
        }
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { readScript(uri) }
            if (loaded == null) {
                Toast.makeText(this@PyImportActivity, "Could not read .py file (invalid or > 2 MB)", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            val (fileName, bytes) = loaded
            showImportDrawerOrDialog(app, fileName, bytes)
        }
    }

    private fun extractUri(intent: Intent?): Uri? {
        intent ?: return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            }
            else -> null
        }
    }

    private fun readScript(uri: Uri): Pair<String, ByteArray>? {
        val rawName = queryDisplayName(this, uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "script.py"
        if (!rawName.lowercase().endsWith(".py")) return null
        val bytes = try {
            contentResolver.openInputStream(uri)?.use { input ->
                readStreamBoundedBytes(input, MAX_SCRIPT_BYTES)
            }
        } catch (e: Exception) {
            LogBuffer.log("Modules", "py import read failed (${e.javaClass.simpleName})")
            null
        } ?: return null
        if (bytes.isEmpty() || bytes.any { it == 0.toByte() }) return null
        return rawName to bytes
    }

    private fun showImportDrawerOrDialog(app: ReiApp, fileName: String, bytes: ByteArray) {
        val fallbackId = fileName.removeSuffix(".py").replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.', '-', '_').ifEmpty { "imported_script" }
        val preview = try {
            when (val parsed = ModuleHeaderParser.parsePythonSource(bytes.toString(Charsets.UTF_8), fallbackId)) {
                is ModuleParseResult.Success -> "ID: ${parsed.config.id} · Name: ${parsed.config.name}"
                is ModuleParseResult.Error -> "File: $fileName"
            }
        } catch (_: Exception) {
            "File: $fileName"
        }
        val subtitle = "$preview · ${bytes.size} bytes"
        val shownOverlay = ActionDrawerOverlay.show(
            context = app,
            title = "Import $fileName",
            subtitle = subtitle,
            actions = listOf(
                DrawerAction("Import as Plugin", primary = true) { runImportAsPlugin(app, bytes, fallbackId) },
                DrawerAction("Import as Task", primary = false) { runImportAsTask(app, bytes, fallbackId) }
            )
        )
        if (shownOverlay) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Import $fileName")
            .setMessage("Import this Python script into Rei as a Plugin or a Task?\n\n$subtitle")
            .setPositiveButton("Plugin") { _, _ -> runImportAsPlugin(app, bytes, fallbackId); finish() }
            .setNeutralButton("Task") { _, _ -> runImportAsTask(app, bytes, fallbackId); finish() }
            .setNegativeButton("Cancel") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun runImportAsPlugin(app: ReiApp, bytes: ByteArray, fallbackId: String) {
        val prefix = CommandManager(app).getTriggerPrefix()
        app.backendExecutor.execute {
            val result = app.moduleRuntime.store.installPythonBytes(bytes, fallbackId = fallbackId)
            val msg = when (result) {
                is ModuleInstallResult.Error -> "Import failed: ${result.message}"
                is ModuleInstallResult.Success -> {
                    app.moduleRuntime.onModuleInstalled(result.config.id, prefix)
                    "Imported plugin: ${result.config.name}"
                }
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun runImportAsTask(app: ReiApp, bytes: ByteArray, fallbackId: String) {
        val prefix = CommandManager(app).getTriggerPrefix()
        app.backendExecutor.execute {
            val source = bytes.toString(Charsets.UTF_8)
            val safeId = when (val parsed = ModuleHeaderParser.parsePythonSource(source, fallbackId)) {
                is ModuleParseResult.Success -> parsed.config.id
                is ModuleParseResult.Error -> fallbackId
            }
            val dir = app.pythonHost.tasksDir
            if (!dir.exists()) dir.mkdirs()
            File(dir, "$safeId.py").writeBytes(bytes)
            app.moduleRuntime.reloadScope("tasks", prefix)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(app, "Imported task: tasks/$safeId.py", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        private const val MAX_SCRIPT_BYTES = 2 * 1024 * 1024
    }
}
