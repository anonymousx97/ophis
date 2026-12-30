package com.anonymousx97.ophis.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.anonymousx97.ophis.BuildConfig
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.backup.BackupAuthException
import com.anonymousx97.ophis.backup.BackupExporter
import com.anonymousx97.ophis.backup.BackupIo
import com.anonymousx97.ophis.backup.BackupRestorePlan
import com.anonymousx97.ophis.backup.BackupRestorer
import com.anonymousx97.ophis.backup.BackupScope
import com.anonymousx97.ophis.backup.buildBackupFileName
import com.anonymousx97.ophis.backup.formatByteSize
import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.manager.SecurityGuard
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm
import com.anonymousx97.ophis.ui.components.SlateCard
import java.io.File
import java.io.FileOutputStream
import java.util.Arrays
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BackupCard(
    app: OphisApp,
    commandManager: CommandManager,
    securityGuard: SecurityGuard,
    border: BorderStroke? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val rhythm = LocalSlateRhythm.current
    val scope = rememberCoroutineScope()
    val appName = stringResource(R.string.app_name)

    var busyLabel by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    var showExportDialog by remember { mutableStateOf(false) }
    var pendingExportScopes by remember { mutableStateOf<Set<BackupScope>>(BackupScope.DEFAULT_EXPORT) }
    var pendingExportPassword by remember { mutableStateOf<CharArray?>(null) }

    var stagedImportFile by remember { mutableStateOf<File?>(null) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var unlockedPassword by remember { mutableStateOf<CharArray?>(null) }
    var restorePlan by remember { mutableStateOf<BackupRestorePlan?>(null) }

    fun clearSecretsAndTemp() {
        pendingExportPassword?.let { Arrays.fill(it, '\u0000') }
        pendingExportPassword = null
        unlockedPassword?.let { Arrays.fill(it, '\u0000') }
        unlockedPassword = null
        stagedImportFile = null
        restorePlan = null
        showPasswordDialog = false
        passwordError = null
        BackupIo.cleanupTempDir(context.noBackupFilesDir)
    }

    DisposableEffect(Unit) {
        onDispose { clearSecretsAndTemp() }
    }

    val exporter = remember(app, commandManager, securityGuard) {
        BackupExporter(
            pythonRoot = app.pythonHost.pythonRoot,
            moduleStore = app.moduleRuntime.store,
            envStore = app.moduleEnvStore,
            overridesStore = app.moduleRuntime.overrides,
            taskStore = app.taskStore,
            commandManager = commandManager,
            securityGuard = securityGuard,
            ramPolicy = app.ramPolicy,
            isDumpHelperEnabled = { app.isDumpHelperNotifEnabled() },
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE
        )
    }

    val restorer = remember(app, commandManager, securityGuard) {
        BackupRestorer(
            pythonRoot = app.pythonHost.pythonRoot,
            moduleStore = app.moduleRuntime.store,
            envStore = app.moduleEnvStore,
            overridesStore = app.moduleRuntime.overrides,
            taskStore = app.taskStore,
            commandManager = commandManager,
            securityGuard = securityGuard,
            ramPolicy = app.ramPolicy,
            setDumpHelperEnabled = { app.setDumpHelperNotifEnabled(it) },
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE
        )
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        val pw = pendingExportPassword
        val exportScopes = pendingExportScopes
        if (uri == null || pw == null) {
            pw?.let { Arrays.fill(it, '\u0000') }
            pendingExportPassword = null
            return@rememberLauncherForActivityResult
        }
        pendingExportPassword = null
        busyLabel = "Encrypting backup…"
        statusMsg = null
        scope.launch {
            val tmpFile = File(BackupIo.tempDir(context.noBackupFilesDir), "export.json.aes")
            try {
                val res = withContext(Dispatchers.IO) {
                    val result = exporter.exportToFile(tmpFile, exportScopes, pw)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        tmpFile.inputStream().use { ins -> BackupIo.copyChunked(ins, out) }
                    } ?: error("Could not open destination file")
                    result
                }
                statusIsError = false
                statusMsg = buildString {
                    append("Exported ${res.fileCount} file(s)")
                    if (res.envKeyCount > 0) append(", ${res.envKeyCount} env key(s)")
                    append(" (${formatByteSize(res.encryptedBytes)})")
                }
            } catch (e: Exception) {
                statusIsError = true
                statusMsg = "Export failed: ${e.message ?: "I/O error"}"
            } finally {
                Arrays.fill(pw, '\u0000')
                tmpFile.delete()
                BackupIo.cleanupTempDir(context.noBackupFilesDir)
                busyLabel = null
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyLabel = "Reading backup…"
        statusMsg = null
        scope.launch {
            val encFile = File(BackupIo.tempDir(context.noBackupFilesDir), "import.json.aes")
            try {
                withContext(Dispatchers.IO) {
                    encFile.parentFile?.mkdirs()
                    context.contentResolver.openInputStream(uri)?.use { ins ->
                        FileOutputStream(encFile).use { outs -> BackupIo.copyChunked(ins, outs) }
                    } ?: error("Could not open backup file")
                }
                stagedImportFile = encFile
                passwordError = null
                showPasswordDialog = true
            } catch (e: Exception) {
                encFile.delete()
                statusIsError = true
                statusMsg = "Import failed: ${e.message ?: "I/O error"}"
            } finally {
                busyLabel = null
            }
        }
    }

    SlateCard(border = border) {
        Text(
            text = "Encrypted Backup",
            fontSize = rhythm.emphasisSize,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(rhythm.tightGap))
        Text(
            text = "Export/restore plugins, adapters, tasks, env secrets, overrides, and settings as an AES-256-GCM .json.aes archive.",
            fontSize = rhythm.bodySize,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(rhythm.groupGap))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                enabled = busyLabel == null,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    statusMsg = null
                    showExportDialog = true
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
            ) {
                Text(stringResource(R.string.backup_export))
            }
            OutlinedButton(
                enabled = busyLabel == null,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    statusMsg = null
                    importLauncher.launch(arrayOf("application/octet-stream", "application/json", "*/*"))
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
            ) {
                Text(stringResource(R.string.backup_import))
            }
        }
        busyLabel?.let { label ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = rhythm.formGap)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(label, fontSize = rhythm.captionSize, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        statusMsg?.let { msg ->
            Text(
                text = msg,
                color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                fontSize = rhythm.bodySize,
                modifier = Modifier.padding(top = rhythm.formGap)
            )
        }
    }

    if (showExportDialog) {
        ExportBackupDialog(
            initialScopes = pendingExportScopes,
            onConfirm = { scopes, pw ->
                showExportDialog = false
                pendingExportScopes = scopes
                pendingExportPassword = pw
                exportLauncher.launch(buildBackupFileName(appName, BuildConfig.VERSION_NAME))
            },
            onDismiss = { showExportDialog = false }
        )
    }

    if (showPasswordDialog && stagedImportFile != null) {
        ImportPasswordDialog(
            errorMessage = passwordError,
            onUnlock = { pw ->
                val encFile = stagedImportFile ?: return@ImportPasswordDialog
                showPasswordDialog = false
                busyLabel = "Inspecting backup…"
                scope.launch {
                    try {
                        val plan = withContext(Dispatchers.IO) {
                            restorer.inspectAndPlan(encFile, pw)
                        }
                        unlockedPassword = pw
                        passwordError = null
                        restorePlan = plan
                    } catch (e: BackupAuthException) {
                        Arrays.fill(pw, '\u0000')
                        passwordError = e.message ?: "Wrong password"
                        showPasswordDialog = true
                    } catch (e: Exception) {
                        Arrays.fill(pw, '\u0000')
                        clearSecretsAndTemp()
                        statusIsError = true
                        statusMsg = "Invalid backup: ${e.message ?: "corrupted file"}"
                    } finally {
                        busyLabel = null
                    }
                }
            },
            onDismiss = { clearSecretsAndTemp() }
        )
    }

    restorePlan?.let { plan ->
        RestorePreviewDialog(
            plan = plan,
            onConfirm = { selectedScopes, forceDiverged ->
                val encFile = stagedImportFile
                val pw = unlockedPassword
                if (encFile == null || pw == null) {
                    clearSecretsAndTemp()
                    return@RestorePreviewDialog
                }
                restorePlan = null
                unlockedPassword = null
                busyLabel = "Restoring backup…"
                scope.launch {
                    val stageDir = File(BackupIo.tempDir(context.noBackupFilesDir), "stage")
                    try {
                        val res = withContext(Dispatchers.IO) {
                            val result = restorer.applyRestore(encFile, pw, selectedScopes, forceDiverged, stageDir)
                            securityGuard.refreshCache()
                            commandManager.warmCache()
                            val prefixes = commandManager.getTriggerPrefixes()
                            val closing = commandManager.getClosingTrigger()
                            app.moduleRuntime.reloadAll(prefixes, closing)
                            app.taskScheduler.rescheduleAll()
                            result
                        }
                        statusIsError = false
                        statusMsg = buildString {
                            append("Restored ${res.writtenFiles} file(s)")
                            if (res.skippedUpToDate > 0) append(", ${res.skippedUpToDate} unchanged")
                            if (res.skippedBundled > 0) append(", ${res.skippedBundled} bundled skipped")
                            if (res.restoredEnvKeys > 0) append(", ${res.restoredEnvKeys} env key(s)")
                            if (res.globalPausedForced) append(" • Global Pause ON")
                            if (res.warnings.isNotEmpty()) append(" (${res.warnings.size} warning(s))")
                        }
                    } catch (e: Exception) {
                        statusIsError = true
                        statusMsg = "Restore failed: ${e.message ?: "I/O error"}"
                    } finally {
                        Arrays.fill(pw, '\u0000')
                        clearSecretsAndTemp()
                        busyLabel = null
                    }
                }
            },
            onDismiss = { clearSecretsAndTemp() }
        )
    }
}
