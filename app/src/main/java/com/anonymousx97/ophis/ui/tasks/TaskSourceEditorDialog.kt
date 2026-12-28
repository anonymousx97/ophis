package com.anonymousx97.ophis.ui.tasks

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anonymousx97.ophis.R

internal val DEFAULT_TASK_TEMPLATE: String = """
    ID = "my_task"
    NAME = "My Task"
    VERSION = "1.0.0"
    DESCRIPTION = "Standalone scheduled or event-driven task."
    ENABLED = True
    ALLOW_MULTIPLE = False
    # Optional triggers (can also be added from the Tasks UI):
    # SCHEDULE = "0 9 * * *"
    # EVENTS = ["screen_unlock"]
    # ON_LAUNCH = ["com.example.app"]
    # ON_LEAVE = ["com.example.app"]

    import sdk

    def main(*args, **kwargs):
        event = kwargs.get("event")
        sdk.show_notification("My Task", f"Triggered: {event or 'schedule'}")
""".trimIndent()

@Composable
internal fun TaskSourceEditorDialog(
    title: String,
    initialSource: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var source by remember(initialSource) { mutableStateOf(initialSource) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = source,
                onValueChange = { source = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 380.dp)
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(source) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.commands_cancel)) }
        }
    )
}
