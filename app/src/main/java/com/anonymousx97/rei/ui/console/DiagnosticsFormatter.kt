package com.anonymousx97.rei.ui.console

import android.content.Context
import android.os.Build
import com.anonymousx97.rei.BuildConfig
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.LogBuffer
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.service.MediaImeService
import com.anonymousx97.rei.service.MediaNotificationListener
import com.anonymousx97.rei.service.OverlayWindowSupport
import com.anonymousx97.rei.storage.ConfinedStorage

/**
 * Builds a privacy-safe diagnostic summary for clipboard export.
 * Omits user text, env values, dev tokens, and allowlisted package names.
 */
internal object DiagnosticsFormatter {
    private const val MAX_LOG_LINES = 60
    private val SECRET_KV_RE = Regex("(?i)(token|secret|password|apikey|api_key|authorization|bearer)[=:\\s]+[^\\s,;]+")

    fun redactLine(line: String): String = SECRET_KV_RE.replace(line) { m -> "${m.groupValues[1]}=<redacted>" }

    fun build(
        context: Context,
        app: ReiApp,
        securityGuard: SecurityGuard,
        includeVerbose: Boolean = false
    ): String {
        val sb = StringBuilder()
        sb.appendLine("=== Rei Diagnostics (sanitized) ===")
        sb.appendLine("version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        sb.appendLine("api: ${Build.VERSION.SDK_INT} (release=${Build.VERSION.RELEASE})")
        sb.appendLine("abis: ${Build.SUPPORTED_ABIS.joinToString(",")}")
        sb.appendLine("python_ready: ${app.pythonHost.isStarted()}")
        sb.appendLine("dev_mode_enabled: ${app.devModeConfig.isEnabled()}")

        sb.appendLine("--- Permissions ---")
        sb.appendLine("overlay: ${OverlayWindowSupport.canDrawOverlays(context)}")
        sb.appendLine("notification_listener: ${MediaNotificationListener.hasNotificationAccess(context)}")
        sb.appendLine("ime_enabled: ${MediaImeService.isImeEnabled(context)}")
        sb.appendLine("storage: ${ConfinedStorage.hasStoragePermission(context)}")
        sb.appendLine("write_settings: ${app.deviceController.canWriteSettings()}")
        sb.appendLine("dnd_access: ${app.deviceController.hasDndAccess()}")

        sb.appendLine("--- Security ---")
        sb.appendLine("paused: ${securityGuard.isPaused()}")
        sb.appendLine("deferred_notifications: ${securityGuard.isDeferredNotificationsEnabled()}")
        sb.appendLine("allowed_apps_count: ${securityGuard.getAllowedApps().size}")

        sb.appendLine("--- Memory ---")
        sb.appendLine("max_ram_mb: ${app.ramPolicy.getMaxRamMb()}")
        sb.appendLine("managed_ram_bytes: ${app.currentManagedRamBytes()}")
        sb.appendLine("mem_store_bytes: ${app.memStore.totalBytes()}")
        val breakdown = app.memStore.breakdownByModule()
        if (breakdown.isNotEmpty()) {
            val summary = breakdown.entries.sortedByDescending { it.value }
                .joinToString(", ") { "${it.key}=${it.value}B" }
            sb.appendLine("mem_by_module: $summary")
        }

        sb.appendLine("--- Recent Logs (max $MAX_LOG_LINES) ---")
        val lines = LogBuffer.dump(includeVerbose = includeVerbose)
            .lineSequence()
            .filter { it.isNotBlank() }
            .toList()
            .takeLast(MAX_LOG_LINES)
        if (lines.isEmpty()) {
            sb.appendLine("(empty)")
        } else {
            for (line in lines) {
                sb.appendLine(redactLine(line))
            }
        }
        return sb.toString().trimEnd()
    }
}
