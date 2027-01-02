package com.anonymousx97.rei.ui.console

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateDivider

@Composable
internal fun RestartPythonDialog(
    restarting: Boolean,
    onSoftRestart: () -> Unit,
    onHardRestart: () -> Unit,
    onDismiss: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.console_restart_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(rhythm.formGap)) {
                Text(
                    text = stringResource(R.string.console_restart_soft_desc),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onSoftRestart,
                    enabled = !restarting,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.console_restart_soft))
                }
                SlateDivider()
                Text(
                    text = stringResource(R.string.console_restart_hard_desc),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onHardRestart,
                    enabled = !restarting,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.console_restart_hard))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.commands_cancel))
            }
        }
    )
}
