package com.anonymousx97.ophis.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.module.DepInstallPlan
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm
import com.anonymousx97.ophis.ui.components.SlateTextField

@Composable
internal fun InstallDepDialog(
    input: String,
    checking: Boolean,
    installing: Boolean,
    plan: DepInstallPlan?,
    onInputChange: (String) -> Unit,
    onCheck: (String) -> Unit,
    onInstall: (String) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val rhythm = LocalSlateRhythm.current
    val working = checking || installing

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.python_deps_add_title)) },
        text = {
            Column {
                when {
                    working -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(vertical = 12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(
                            text = stringResource(
                                if (checking) R.string.python_deps_checking
                                else R.string.python_deps_installing
                            ),
                            fontSize = rhythm.bodySize,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    plan != null -> {
                        if (plan.requested.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    R.string.python_deps_plan_found,
                                    plan.requested.joinToString(", ")
                                ),
                                fontSize = rhythm.bodySize,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (plan.deps.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(rhythm.tightGap))
                            Text(
                                text = stringResource(
                                    R.string.python_deps_plan_deps,
                                    plan.deps.size,
                                    plan.deps.joinToString(", ")
                                ),
                                fontSize = rhythm.captionSize,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (plan.requested.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(rhythm.tightGap))
                            Text(
                                text = stringResource(
                                    R.string.python_deps_plan_size,
                                    formatDepSize(plan.totalBytes)
                                ),
                                fontSize = rhythm.captionSize,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (plan.errors.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(rhythm.tightGap))
                            Text(
                                text = plan.errors.joinToString("\n"),
                                fontSize = rhythm.captionSize,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.python_deps_add_hint),
                            fontSize = rhythm.captionSize,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(rhythm.formGap))
                        SlateTextField(
                            value = input,
                            onValueChange = onInputChange,
                            label = { Text(stringResource(R.string.python_deps_add_label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (plan == null) {
                TextButton(
                    enabled = !working && input.isNotBlank(),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onCheck(input.trim())
                    }
                ) { Text(stringResource(R.string.python_deps_check_action)) }
            } else if (plan.ok) {
                TextButton(
                    enabled = !working,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onInstall(input.trim())
                    }
                ) { Text(stringResource(R.string.python_deps_install_action)) }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !working,
                onClick = { if (plan != null) onBack() else onDismiss() }
            ) {
                Text(
                    stringResource(
                        if (plan != null) R.string.process_text_back
                        else R.string.backup_import_cancel
                    )
                )
            }
        }
    )
}
