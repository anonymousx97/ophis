package com.anonymousx97.ophis.backup

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BackupScope(
    val id: String,
    val label: String,
    val defaultExport: Boolean = true
) {
    PLUGINS("plugins", "Plugins"),
    ADAPTERS("adapters", "Adapters"),
    TASKS("tasks", "Tasks"),
    BUILTINS("builtins", "Built-ins"),
    SDK("sdk", "SDK"),
    PACKAGES("packages", "Python packages", defaultExport = false),
    ENV("env", "Env secrets"),
    OVERRIDES("overrides", "Module overrides"),
    TASKS_META("tasks_meta", "Task schedules & triggers"),
    SETTINGS("settings", "App settings");

    companion object {
        val DEFAULT_EXPORT: Set<BackupScope> = entries.filter { it.defaultExport }.toSet()

        fun fromId(id: String): BackupScope? = entries.firstOrNull { it.id == id }

        fun scopeForRelPath(relPath: String): BackupScope? {
            val top = relPath.substringBefore('/', "")
            return when (top) {
                "plugins" -> PLUGINS
                "adapters" -> ADAPTERS
                "tasks" -> TASKS
                "builtins" -> BUILTINS
                "sdk" -> SDK
                "packages" -> PACKAGES
                else -> null
            }
        }
    }
}

enum class BundledFileStatus {
    USER_FILE,
    UP_TO_DATE,
    STOCK_VERSION_DIFF,
    CUSTOM_COMPATIBLE,
    CUSTOM_DIVERGED
}

data class PlannedFileEntry(
    val relPath: String,
    val scope: BackupScope,
    val status: BundledFileStatus,
    val existsLocally: Boolean,
    val localModified: Boolean,
    val sizeBytes: Long
)

data class BackupRestorePlan(
    val schema: Int,
    val createdAtMs: Long,
    val backupAppVersion: String,
    val backupAppVersionCode: Int,
    val currentAppVersion: String,
    val currentAppVersionCode: Int,
    val presentScopes: Set<BackupScope>,
    val files: List<PlannedFileEntry>,
    val envModuleCount: Int,
    val envKeyCount: Int,
    val overrideCount: Int,
    val taskJobCount: Int,
    val hasSettings: Boolean
) {
    val isVersionDifferent: Boolean
        get() = backupAppVersion != currentAppVersion || backupAppVersionCode != currentAppVersionCode

    val divergedBundledFiles: List<PlannedFileEntry>
        get() = files.filter { it.status == BundledFileStatus.CUSTOM_DIVERGED }

    val stockSkippedFiles: List<PlannedFileEntry>
        get() = files.filter { it.status == BundledFileStatus.STOCK_VERSION_DIFF }

    fun countFilesForScope(scope: BackupScope): Int =
        files.count { it.scope == scope }

    fun countOverwriteForScope(scope: BackupScope): Int =
        files.count { it.scope == scope && it.existsLocally && it.status != BundledFileStatus.UP_TO_DATE }
}

data class BackupExportResult(
    val fileCount: Int,
    val envModuleCount: Int,
    val envKeyCount: Int,
    val overrideCount: Int,
    val taskJobCount: Int,
    val includedSettings: Boolean,
    val encryptedBytes: Long
)

data class BackupRestoreResult(
    val writtenFiles: Int,
    val skippedUpToDate: Int,
    val skippedBundled: Int,
    val restoredEnvKeys: Int,
    val restoredOverrides: Int,
    val restoredTasks: Int,
    val restoredSettings: Boolean,
    val globalPausedForced: Boolean,
    val warnings: List<String> = emptyList()
)

class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

class BackupAuthException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal fun buildBackupFileName(
    appName: String,
    versionName: String,
    nowMs: Long = System.currentTimeMillis()
): String {
    val safeApp = appName.trim().replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifEmpty { "Ophis" }
    val safeVer = versionName.trim().replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifEmpty { "0.0.0" }
    val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date(nowMs))
    return "$safeApp-v$safeVer-$stamp.json.aes"
}

internal fun formatByteSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
