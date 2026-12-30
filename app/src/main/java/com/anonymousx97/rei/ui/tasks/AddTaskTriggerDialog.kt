package com.anonymousx97.rei.ui.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import com.anonymousx97.rei.task.ScheduledJob
import com.anonymousx97.rei.task.TaskSchedule
import com.anonymousx97.rei.ui.components.AppEntry
import com.anonymousx97.rei.ui.components.AppPickerDialog
import com.anonymousx97.rei.ui.components.SlateTextField
import com.anonymousx97.rei.ui.components.loadAppEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddTaskTriggerDialog(
    taskId: String,
    onDismiss: () -> Unit,
    onSave: (List<ScheduledJob>) -> Unit
) {
    val context = LocalContext.current
    val kinds = listOf("cron", "every", "after", "event", "on_launch", "on_leave")
    var selectedKind by remember { mutableStateOf("cron") }
    var valueText by remember { mutableStateOf("0 9 * * *") }
    var selectedEvents by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedApps by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showAppPicker by remember { mutableStateOf(false) }
    var appEntries by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var appsLoading by remember { mutableStateOf(false) }
    var argsText by remember { mutableStateOf("") }
    var kwargsText by remember { mutableStateOf("") }
    var allowMultiple by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(showAppPicker) {
        if (showAppPicker) {
            appsLoading = true
            appEntries = withContext(Dispatchers.IO) {
                loadAppEntries(context, selectedApps, allowedPool = null)
            }
            appsLoading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add trigger · $taskId") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    kinds.forEach { k ->
                        FilterChip(
                            selected = selectedKind == k,
                            onClick = {
                                selectedKind = k
                                errorMsg = null
                                valueText = when (k) {
                                    "cron" -> "0 9 * * *"
                                    "every" -> "3600"
                                    "after" -> "60"
                                    else -> ""
                                }
                            },
                            label = { Text(k) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))

                when (selectedKind) {
                    "event" -> {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically
                        ) {
                            TaskSchedule.SUPPORTED_EVENTS.forEach { ev ->
                                val picked = ev in selectedEvents
                                FilterChip(
                                    selected = picked,
                                    onClick = {
                                        selectedEvents = if (picked) selectedEvents - ev else selectedEvents + ev
                                    },
                                    label = { Text(ev) }
                                )
                            }
                        }
                    }
                    "on_launch", "on_leave" -> {
                        OutlinedButton(onClick = { showAppPicker = true }, shape = RoundedCornerShape(10.dp)) {
                            Text("${stringResource(R.string.tasks_pick_apps)} (${selectedApps.size})")
                        }
                    }
                    else -> {
                        SlateTextField(
                            value = valueText,
                            onValueChange = { valueText = it },
                            label = { Text(if (selectedKind == "cron") "Cron (m h dom mon dow)" else "Seconds") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                SlateTextField(
                    value = argsText,
                    onValueChange = { argsText = it; errorMsg = null },
                    label = { Text("Args (JSON array)") },
                    placeholder = { Text("[\"good morning\", 30]") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                SlateTextField(
                    value = kwargsText,
                    onValueChange = { kwargsText = it; errorMsg = null },
                    label = { Text("Kwargs (JSON object)") },
                    placeholder = { Text("{\"target\": \"notes\", \"silent\": true}") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Allow overlapping runs", modifier = Modifier.weight(1f))
                    Switch(checked = allowMultiple, onCheckedChange = { allowMultiple = it })
                }
                errorMsg?.let {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val argsValid = try { JSONArray(argsText.ifBlank { "[]" }).toString() } catch (_: Exception) {
                    errorMsg = "Args must be a valid JSON array"
                    return@TextButton
                }
                val kwargsValid = try { JSONObject(kwargsText.ifBlank { "{}" }).toString() } catch (_: Exception) {
                    errorMsg = "Kwargs must be a valid JSON object"
                    return@TextButton
                }
                val targets = when (selectedKind) {
                    "event" -> selectedEvents.toList()
                    "on_launch", "on_leave" -> selectedApps.toList()
                    else -> listOf(valueText.trim())
                }
                if (targets.isEmpty() || targets.any { it.isBlank() }) {
                    errorMsg = "Select at least one trigger value, event, or app"
                    return@TextButton
                }
                val created = targets.map { v ->
                    ScheduledJob(
                        id = "usr-${UUID.randomUUID().toString().take(8)}",
                        taskId = taskId,
                        kind = selectedKind,
                        value = v,
                        argsJson = argsValid,
                        kwargsJson = kwargsValid,
                        allowMultiple = allowMultiple,
                        source = ScheduledJob.SOURCE_USER
                    )
                }
                onSave(created)
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.commands_cancel)) }
        }
    )

    if (showAppPicker) {
        AppPickerDialog(
            title = stringResource(R.string.tasks_pick_apps),
            apps = appEntries,
            loading = appsLoading,
            selectedPackages = selectedApps,
            unavailableLabel = "Unavailable",
            onToggle = { pkg, sel -> selectedApps = if (sel) selectedApps + pkg else selectedApps - pkg },
            onSetSelected = { selectedApps = it },
            onDismiss = { showAppPicker = false }
        )
    }
}
