package com.anonymousx97.ophis.ui.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.task.ScheduledJob
import com.anonymousx97.ophis.task.TaskFileMeta
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm
import com.anonymousx97.ophis.ui.components.SlateCard
import com.anonymousx97.ophis.ui.components.SlateDivider

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskCard(
    taskId: String,
    meta: TaskFileMeta?,
    jobs: List<ScheduledJob>,
    onRunNow: () -> Unit,
    onAddTrigger: () -> Unit,
    onEnv: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onToggleJob: (ScheduledJob, Boolean) -> Unit,
    onDeleteJob: (ScheduledJob) -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    var triggersExpanded by remember(taskId) { mutableStateOf(false) }

    SlateCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.DateRange,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = meta?.name ?: taskId,
                    fontSize = rhythm.bodySize,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                meta?.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    Text(
                        text = desc,
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TextButton(onClick = onRunNow) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(2.dp))
                Text(stringResource(R.string.tasks_run_now), fontSize = rhythm.captionSize, maxLines = 1)
            }
        }

        Spacer(modifier = Modifier.height(rhythm.tightGap))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = triggersExpanded,
                    onClick = { triggersExpanded = !triggersExpanded },
                    label = { Text("Triggers (${jobs.size})", fontSize = rhythm.captionSize, maxLines = 1) }
                )
                AssistChip(
                    onClick = onAddTrigger,
                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(stringResource(R.string.tasks_add_trigger), fontSize = rhythm.captionSize, maxLines = 1) }
                )
                AssistChip(
                    onClick = onEnv,
                    label = {
                        Text(
                            if (meta != null && meta.env.isNotEmpty()) "Env (${meta.env.size})" else "Env",
                            fontSize = rhythm.captionSize,
                            maxLines = 1
                        )
                    }
                )
            }
            if (onEdit != null || onDelete != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onEdit != null) {
                        IconButton(onClick = onEdit, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit task", modifier = Modifier.size(18.dp))
                        }
                    }
                    if (onDelete != null) {
                        IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete task",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        if (triggersExpanded && jobs.isNotEmpty()) {
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            for (job in jobs) {
                TaskJobRow(job = job, onToggle = onToggleJob, onDelete = onDeleteJob)
            }
        }
    }
}

@Composable
private fun TaskJobRow(
    job: ScheduledJob,
    onToggle: (ScheduledJob, Boolean) -> Unit,
    onDelete: (ScheduledJob) -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${job.kind}: ${job.value}",
                fontSize = rhythm.captionSize,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val metaLine = buildString {
                append(job.source)
                if (job.runCount > 0) append(" · ${job.runCount} run(s)")
                if (job.allowMultiple) append(" · multi")
                if (!job.lastError.isNullOrBlank()) append(" · err: ${job.lastError}")
            }
            Text(
                text = metaLine,
                fontSize = rhythm.captionSize,
                color = if (!job.lastError.isNullOrBlank()) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = job.enabled && !job.paused,
            onCheckedChange = { onToggle(job, it) }
        )
        if (job.source != ScheduledJob.SOURCE_DECLARED) {
            IconButton(onClick = { onDelete(job) }) {
                Icon(Icons.Default.Delete, contentDescription = "Delete trigger", modifier = Modifier.size(18.dp))
            }
        }
    }
}
