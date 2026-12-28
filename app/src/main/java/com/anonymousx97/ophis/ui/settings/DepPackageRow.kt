package com.anonymousx97.ophis.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.anonymousx97.ophis.py.InstalledPackage
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DepsBulkBar(
    allSelected: Boolean,
    selectedCount: Int,
    onToggleSelectAll: () -> Unit,
    onDeleteSelected: () -> Unit,
    onDeleteAll: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    val haptic = LocalHapticFeedback.current
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onToggleSelectAll() },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                stringResource(if (allSelected) R.string.python_deps_clear_selection else R.string.python_deps_select_all),
                fontSize = rhythm.captionSize,
                maxLines = 1
            )
        }
        if (selectedCount > 0) {
            TextButton(
                onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onDeleteSelected() },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    stringResource(R.string.python_deps_delete_selected, selectedCount),
                    color = MaterialTheme.colorScheme.error,
                    fontSize = rhythm.captionSize,
                    maxLines = 1
                )
            }
        }
        TextButton(
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onDeleteAll() },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                stringResource(R.string.python_deps_delete_all),
                color = MaterialTheme.colorScheme.error,
                fontSize = rhythm.captionSize,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun DepPackageRow(
    pkg: InstalledPackage,
    checked: Boolean,
    requiredBy: List<String>,
    subDeps: List<InstalledPackage>,
    subExpanded: Boolean,
    onToggleChecked: () -> Unit,
    onToggleSubDeps: () -> Unit,
    onDelete: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    val haptic = LocalHapticFeedback.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(interactionSource = null, indication = null) { onToggleChecked() }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = checked, onCheckedChange = { onToggleChecked() })
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = pkg.name,
                    fontSize = rhythm.bodySize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.python_deps_meta, pkg.version.ifBlank { "—" }, formatDepSize(pkg.sizeBytes)),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (requiredBy.isEmpty()) stringResource(R.string.python_deps_required_none)
                    else stringResource(R.string.python_deps_required_by, requiredBy.joinToString(", ")),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (subDeps.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            if (subExpanded) R.string.python_deps_sub_hide else R.string.python_deps_sub_show,
                            subDeps.size
                        ),
                        fontSize = rhythm.captionSize,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable(interactionSource = null, indication = null) { onToggleSubDeps() }
                            .padding(top = 2.dp)
                    )
                }
            }
            IconButton(onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onDelete() }) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.python_deps_delete_one),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
        if (subExpanded && subDeps.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth().padding(start = 48.dp, bottom = 6.dp)) {
                subDeps.forEach { sub ->
                    Text(
                        text = "• ${sub.name} ${sub.version.ifBlank { "—" }} (${formatDepSize(sub.sizeBytes)})",
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 1.dp)
                    )
                }
            }
        }
    }
}
