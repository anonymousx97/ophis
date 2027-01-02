package com.anonymousx97.rei.ui.console

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.manager.DumpRecord
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateDivider

@Composable
internal fun DumpRecordCard(
    record: DumpRecord,
    expanded: Boolean,
    onToggle: () -> Unit,
    onReplay: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    SlateCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggle() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.packageName,
                    fontSize = rhythm.bodySize,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(record.timestamp)
                        append(" · ${record.nodeCount} nodes")
                        if (record.truncated) append(" · truncated")
                    },
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onReplay) {
                Text("Replay", fontSize = rhythm.captionSize, maxLines = 1)
            }
            TextButton(onClick = onCopy) {
                Text("Copy", fontSize = rhythm.captionSize, maxLines = 1)
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "Delete dump",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (expanded) {
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            SelectionContainer {
                Text(
                    text = record.content,
                    fontSize = rhythm.captionSize,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
