package com.anonymousx97.ophis.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.backup.BackupRestorePlan
import com.anonymousx97.ophis.backup.BackupScope
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm
import com.anonymousx97.ophis.ui.components.SlateDivider
import com.anonymousx97.ophis.ui.components.SlateTextField
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ExportBackupDialog(
    initialScopes: Set<BackupScope>,
    onConfirm: (Set<BackupScope>, CharArray) -> Unit,
    onDismiss: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    var selected by remember { mutableStateOf(initialScopes) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export encrypted backup") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "Select what to include. Env secrets are decrypted in RAM and re-encrypted with your password.",
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(rhythm.formGap))
                for (scope in BackupScope.entries) {
                    val checked = scope in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selected = if (checked) selected - scope else selected + scope
                                error = null
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { next ->
                                selected = if (next) selected + scope else selected - scope
                                error = null
                            }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(scope.label, fontSize = rhythm.bodySize)
                            if (scope == BackupScope.PACKAGES) {
                                Text(
                                    "Can make backups large (off by default)",
                                    fontSize = rhythm.captionSize,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(rhythm.formGap))
                SlateDivider()
                Spacer(modifier = Modifier.height(rhythm.formGap))
                SlateTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text("Password (required)") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                SlateTextField(
                    value = confirm,
                    onValueChange = { confirm = it; error = null },
                    label = { Text("Confirm password") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { msg ->
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Text(msg, fontSize = rhythm.captionSize, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    selected.isEmpty() -> error = "Select at least one item to export"
                    password.isEmpty() -> error = "Password is required"
                    password != confirm -> error = "Passwords do not match"
                    else -> {
                        val chars = password.toCharArray()
                        password = ""
                        confirm = ""
                        onConfirm(selected, chars)
                    }
                }
            }) { Text("Choose file") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.backup_import_cancel))
            }
        }
    )
}

@Composable
internal fun ImportPasswordDialog(
    errorMessage: String?,
    onUnlock: (CharArray) -> Unit,
    onDismiss: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    var password by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val shownError = localError ?: errorMessage

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Unlock backup") },
        text = {
            Column {
                Text(
                    text = "Enter the password used to encrypt this .json.aes backup.",
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(rhythm.formGap))
                SlateTextField(
                    value = password,
                    onValueChange = { password = it; localError = null },
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                shownError?.let { msg ->
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Text(msg, fontSize = rhythm.captionSize, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (password.isEmpty()) {
                    localError = "Password is required"
                } else {
                    val chars = password.toCharArray()
                    password = ""
                    onUnlock(chars)
                }
            }) { Text("Preview") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.backup_import_cancel))
            }
        }
    )
}

@Composable
internal fun RestorePreviewDialog(
    plan: BackupRestorePlan,
    onConfirm: (Set<BackupScope>, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    var selected by remember { mutableStateOf(plan.presentScopes) }
    var forceDiverged by remember { mutableStateOf(false) }
    val createdLabel = remember(plan.createdAtMs) {
        if (plan.createdAtMs > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(plan.createdAtMs))
        } else {
            "unknown date"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Restore backup") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "Backup v${plan.backupAppVersion} (${plan.backupAppVersionCode}) • $createdLabel",
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (plan.isVersionDifferent) {
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Text(
                        text = "Version differs from installed v${plan.currentAppVersion}. Stock SDK/built-in files from another version are skipped automatically.",
                        fontSize = rhythm.captionSize,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(modifier = Modifier.height(rhythm.formGap))
                SlateDivider()
                Spacer(modifier = Modifier.height(rhythm.tightGap))

                for (scope in BackupScope.entries) {
                    if (scope !in plan.presentScopes) continue
                    val summary = scopeSummary(plan, scope)
                    val checked = scope in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = if (checked) selected - scope else selected + scope }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { next ->
                                selected = if (next) selected + scope else selected - scope
                            }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(scope.label, fontSize = rhythm.bodySize)
                            Text(summary, fontSize = rhythm.captionSize, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                if (plan.divergedBundledFiles.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(rhythm.formGap))
                    SlateDivider()
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Text(
                        text = "Diverged bundled files (${plan.divergedBundledFiles.size}):",
                        fontSize = rhythm.captionSize,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = plan.divergedBundledFiles.take(6).joinToString("\n") { "• ${it.relPath}" } +
                            if (plan.divergedBundledFiles.size > 6) "\n• …" else "",
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { forceDiverged = !forceDiverged }
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = forceDiverged, onCheckedChange = { forceDiverged = it })
                        Text(
                            text = "Force restore diverged bundled files (not recommended)",
                            fontSize = rhythm.captionSize,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Spacer(modifier = Modifier.height(rhythm.formGap))
                Text(
                    text = "Merge mode: matching files/keys are overwritten; unrelated local items stay untouched. Global Pause will be turned ON after restore.",
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = { onConfirm(selected, forceDiverged) }
            ) { Text("Restore") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.backup_import_cancel))
            }
        }
    )
}

private fun scopeSummary(plan: BackupRestorePlan, scope: BackupScope): String = when (scope) {
    BackupScope.ENV -> "${plan.envModuleCount} module(s), ${plan.envKeyCount} key(s) (values hidden)"
    BackupScope.OVERRIDES -> "${plan.overrideCount} override(s)"
    BackupScope.TASKS_META -> "${plan.taskJobCount} scheduled/event job(s)"
    BackupScope.SETTINGS -> "Triggers, allowlist, RAM & policy (Global Pause forced ON)"
    else -> {
        val total = plan.countFilesForScope(scope)
        val overwrites = plan.countOverwriteForScope(scope)
        if (overwrites > 0) "$total file(s) ($overwrites overwrite)" else "$total file(s)"
    }
}
