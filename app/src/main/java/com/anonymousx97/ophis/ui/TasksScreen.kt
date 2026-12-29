package com.anonymousx97.ophis.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.manager.SecurityGuard
import com.anonymousx97.ophis.module.ModuleHeaderParser
import com.anonymousx97.ophis.module.ModuleLimits
import com.anonymousx97.ophis.module.ModuleParseResult
import com.anonymousx97.ophis.module.ModuleRuntime
import com.anonymousx97.ophis.task.ScheduledJob
import com.anonymousx97.ophis.task.TaskFileMeta
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm
import com.anonymousx97.ophis.ui.components.ScreenTitle
import com.anonymousx97.ophis.ui.components.SlateCard
import com.anonymousx97.ophis.ui.components.StatusPillChip
import com.anonymousx97.ophis.ui.tasks.AddTaskTriggerDialog
import com.anonymousx97.ophis.ui.tasks.DEFAULT_TASK_TEMPLATE
import com.anonymousx97.ophis.ui.tasks.TaskCard
import com.anonymousx97.ophis.ui.tasks.TaskSourceEditorDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun extractTaskId(source: String): String {
    val parsed = ModuleHeaderParser.parsePythonSource(source) as? ModuleParseResult.Success
    return parsed?.config?.id?.takeIf { ModuleLimits.isValidModuleId(it) }
        ?: "task_${System.currentTimeMillis() % 10000}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TasksScreen(
    app: OphisApp,
    commandManager: CommandManager,
    securityGuard: SecurityGuard,
    moduleRuntime: ModuleRuntime
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val rhythm = LocalSlateRhythm.current
    val scope = rememberCoroutineScope()

    var tasksPaused by remember { mutableStateOf(securityGuard.isTasksPaused()) }
    var globalPaused by remember { mutableStateOf(securityGuard.isPaused()) }
    var hasActiveJobs by remember { mutableStateOf(app.taskScheduler.hasAnyActiveJobs()) }
    var taskMetas by remember { mutableStateOf(app.taskScheduler.taskMetaList) }
    var jobs by remember { mutableStateOf<List<ScheduledJob>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var addTriggerForTask by remember { mutableStateOf<String?>(null) }
    var envTask by remember { mutableStateOf<Pair<String, TaskFileMeta?>?>(null) }
    var showNewTaskEditor by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TaskFileMeta?>(null) }
    var deletingTask by remember { mutableStateOf<TaskFileMeta?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    fun refresh() {
        tasksPaused = securityGuard.isTasksPaused()
        globalPaused = securityGuard.isPaused()
        hasActiveJobs = app.taskScheduler.hasAnyActiveJobs()
        taskMetas = app.taskScheduler.taskMetaList
        scope.launch {
            jobs = withContext(Dispatchers.IO) { app.taskStore.list() }
            hasActiveJobs = app.taskScheduler.hasAnyActiveJobs()
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val importTaskLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            statusMsg = null
            try {
                val (fileName, size) = withContext(Dispatchers.IO) {
                    val content = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Cannot read file")
                    if (content.size > 2 * 1024 * 1024 || content.any { it == 0.toByte() }) {
                        throw IllegalArgumentException("Invalid or oversized .py file")
                    }
                    val safeId = extractTaskId(content.toString(Charsets.UTF_8))
                    val dir = app.pythonHost.tasksDir
                    if (!dir.exists()) dir.mkdirs()
                    File(dir, "$safeId.py").writeBytes(content)
                    moduleRuntime.reloadScope("tasks", commandManager.getTriggerPrefix())
                    "$safeId.py" to content.size
                }
                refresh()
                statusMsg = "Imported tasks/$fileName ($size B)"
                statusIsError = false
            } catch (e: Exception) {
                statusMsg = "Import failed: ${e.message ?: e.javaClass.simpleName}"
                statusIsError = true
            } finally {
                busy = false
            }
        }
    }

    val allTaskIds = remember(taskMetas, jobs) {
        buildSet {
            taskMetas.forEach { add(it.id) }
            jobs.forEach { add(it.taskId) }
        }.toList()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = rhythm.screenPaddingH, vertical = rhythm.screenPaddingV)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ScreenTitle(
                    stringResource(R.string.tasks_title),
                    modifier = Modifier.weight(1f),
                    bottomPadding = 0.dp
                )
                IconButton(
                    enabled = !busy,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            busy = true
                            withContext(Dispatchers.IO) {
                                moduleRuntime.reloadScope("tasks", commandManager.getTriggerPrefix())
                            }
                            refresh()
                            statusMsg = "Tasks reloaded (${taskMetas.size})"
                            statusIsError = false
                            busy = false
                        }
                    }
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload tasks")
                }
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        importTaskLauncher.launch(arrayOf("*/*"))
                    },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 36.dp)
                ) {
                    Text(stringResource(R.string.modules_import), fontSize = rhythm.captionSize, maxLines = 1)
                }
            }

            Spacer(modifier = Modifier.height(rhythm.tightGap))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                val listenersActive = !tasksPaused && hasActiveJobs
                StatusPillChip(
                    label = when {
                        tasksPaused -> stringResource(R.string.tasks_paused_label)
                        !hasActiveJobs -> "Off (0 active)"
                        else -> stringResource(R.string.tasks_active_label)
                    },
                    active = listenersActive,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val next = !tasksPaused
                        tasksPaused = next
                        securityGuard.setTasksPaused(next)
                    }
                )
            }

            Spacer(modifier = Modifier.height(rhythm.titleGap))
            if (globalPaused) {
                Text(
                    text = stringResource(R.string.modules_global_paused_note),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
            }
            statusMsg?.let { msg ->
                Text(
                    text = msg,
                    fontSize = rhythm.captionSize,
                    color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
            }

            if (allTaskIds.isEmpty()) {
                Spacer(modifier = Modifier.height(rhythm.groupGap))
                SlateCard {
                    Text(
                        text = stringResource(R.string.tasks_empty),
                        fontSize = rhythm.bodySize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                val metaById = remember(taskMetas) { taskMetas.associateBy { it.id } }
                val jobsByTask = remember(jobs) { jobs.groupBy { it.taskId } }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(rhythm.cardGap),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(allTaskIds, key = { it }) { taskId ->
                        val meta = metaById[taskId]
                        TaskCard(
                            taskId = taskId,
                            meta = meta,
                            jobs = jobsByTask[taskId].orEmpty(),
                            onRunNow = {
                                app.runTaskNow(taskId, "[]", "{}")
                                statusMsg = "Triggered $taskId"
                                statusIsError = false
                            },
                            onAddTrigger = { addTriggerForTask = taskId },
                            onEnv = { envTask = taskId to meta },
                            onEdit = meta?.let { m -> { editingTask = m } },
                            onDelete = meta?.let { m -> { deletingTask = m } },
                            onToggleJob = { job, active ->
                                scope.launch {
                                    withContext(Dispatchers.IO) { app.taskScheduler.setPaused(job.id, !active) }
                                    refresh()
                                }
                            },
                            onDeleteJob = { job ->
                                scope.launch {
                                    withContext(Dispatchers.IO) { app.taskScheduler.cancel(job.id) }
                                    refresh()
                                }
                            }
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showNewTaskEditor = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.tasks_new_script))
        }
    }

    envTask?.let { (taskId, meta) ->
        com.anonymousx97.ophis.ui.modules.ModuleEnvDialog(
            title = meta?.name ?: taskId,
            moduleId = taskId,
            declaredKeys = meta?.env.orEmpty(),
            envStore = app.moduleEnvStore,
            onDismiss = { envTask = null }
        )
    }

    addTriggerForTask?.let { taskId ->
        AddTaskTriggerDialog(
            taskId = taskId,
            onDismiss = { addTriggerForTask = null },
            onSave = { createdJobs ->
                scope.launch {
                    withContext(Dispatchers.IO) { createdJobs.forEach { app.taskScheduler.schedule(it) } }
                    refresh()
                    statusMsg = "Added ${createdJobs.size} trigger(s) for $taskId"
                    statusIsError = false
                    addTriggerForTask = null
                }
            }
        )
    }

    if (showNewTaskEditor) {
        TaskSourceEditorDialog(
            title = stringResource(R.string.tasks_new_script),
            initialSource = DEFAULT_TASK_TEMPLATE,
            onDismiss = { showNewTaskEditor = false },
            onSave = { source ->
                val safeId = extractTaskId(source)
                scope.launch {
                    withContext(Dispatchers.IO) {
                        val dir = app.pythonHost.tasksDir
                        if (!dir.exists()) dir.mkdirs()
                        File(dir, "$safeId.py").writeText(source, Charsets.UTF_8)
                        moduleRuntime.reloadScope("tasks", commandManager.getTriggerPrefix())
                    }
                    refresh()
                    statusMsg = "Saved tasks/$safeId.py"
                    statusIsError = false
                    showNewTaskEditor = false
                }
            }
        )
    }

    editingTask?.let { meta ->
        var existingSource by remember(meta.path) { mutableStateOf<String?>(null) }
        LaunchedEffect(meta.path) {
            existingSource = withContext(Dispatchers.IO) {
                try { File(meta.path).readText(Charsets.UTF_8) } catch (_: Exception) { "" }
            }
        }
        val loadedSource = existingSource
        if (loadedSource != null) {
            TaskSourceEditorDialog(
                title = "Edit ${meta.fileName}",
                initialSource = loadedSource,
                onDismiss = { editingTask = null },
                onSave = { source ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            try { File(meta.path).writeText(source, Charsets.UTF_8) } catch (_: Exception) {}
                            moduleRuntime.reloadScope("tasks", commandManager.getTriggerPrefix())
                        }
                        refresh()
                        statusMsg = "Updated ${meta.fileName}"
                        statusIsError = false
                        editingTask = null
                    }
                }
            )
        }
    }

    deletingTask?.let { meta ->
        AlertDialog(
            onDismissRequest = { deletingTask = null },
            title = { Text("Delete ${meta.name}?") },
            text = { Text("Removes ${meta.fileName} and cancels all triggers bound to it.") },
            confirmButton = {
                TextButton(onClick = {
                    deletingTask = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            app.taskStore.list()
                                .filter { it.taskId == meta.id }
                                .forEach { app.taskScheduler.cancel(it.id) }
                            try { File(meta.path).delete() } catch (_: Exception) {}
                            moduleRuntime.reloadScope("tasks", commandManager.getTriggerPrefix())
                        }
                        refresh()
                        statusMsg = "Deleted ${meta.fileName}"
                        statusIsError = false
                    }
                }) {
                    Text(stringResource(R.string.delete_confirm_button), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingTask = null }) { Text(stringResource(R.string.commands_cancel)) }
            }
        )
    }
}
