package com.anonymousx97.rei.ui.modules

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.anonymousx97.rei.R
import com.anonymousx97.rei.module.StoredAdapterRecord
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.components.SlateItemCard

@Composable
internal fun AdapterListItem(
    adapter: StoredAdapterRecord,
    onEditScript: () -> Unit,
    onResetOrDelete: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    SlateItemCard {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = adapter.packageName,
                fontWeight = FontWeight.Bold,
                fontSize = rhythm.emphasisSize,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "adapters/${adapter.packageName}.py · " +
                    if (adapter.isBundled) "bundled" else "custom",
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.modules_action_script),
                    fontSize = rhythm.bodySize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(
                        interactionSource = null,
                        indication = null,
                        onClick = onEditScript
                    )
                )
                Text(
                    text = " | ",
                    fontSize = rhythm.bodySize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(
                        if (adapter.isBundled) R.string.modules_action_reset else R.string.modules_action_delete
                    ),
                    fontSize = rhythm.bodySize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.clickable(
                        interactionSource = null,
                        indication = null,
                        onClick = onResetOrDelete
                    )
                )
            }
        }
    }
}
