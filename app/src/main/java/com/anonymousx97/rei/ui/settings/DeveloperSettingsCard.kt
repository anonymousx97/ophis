package com.anonymousx97.rei.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.service.assistant.setClipboardText
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateDivider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DeveloperSettingsCard(
    app: ReiApp,
    devModeEnabled: Boolean,
    devModePort: Int,
    onDevModeStateChanged: (enabled: Boolean, port: Int) -> Unit,
    border: BorderStroke
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val rhythm = LocalSlateRhythm.current

    var devModeStatus by remember { mutableStateOf<String?>(null) }
    var devToolsExpanded by remember { mutableStateOf(false) }
    var showDevTester by remember { mutableStateOf(false) }
    val devTokenCopiedMsg = stringResource(R.string.devmode_token_copied)
    val devTokenRegenMsg = stringResource(R.string.devmode_token_regenerated)

    SlateCard(border = border) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.devmode_title),
                    fontSize = rhythm.emphasisSize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                Text(
                    text = if (devModeEnabled) {
                        stringResource(R.string.devmode_desc_on, devModePort)
                    } else {
                        stringResource(R.string.devmode_desc_off)
                    },
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = devModeEnabled,
                onCheckedChange = { next ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onDevModeStateChanged(next, devModePort)
                    devModeStatus = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            app.devModeConfig.setEnabled(next)
                            app.syncDevModeServer()
                        }
                        onDevModeStateChanged(next, app.activeDevModePort() ?: app.devModeConfig.getPort())
                    }
                }
            )
        }
        if (devModeEnabled) {
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val token = app.devModeConfig.getOrCreateToken()
                        setClipboardText(context, "Rei Dev Token", token, sensitive = true)
                        devModeStatus = devTokenCopiedMsg
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
                ) {
                    Text(stringResource(R.string.devmode_copy_token), maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        app.devModeConfig.regenerateToken()
                        devModeStatus = devTokenRegenMsg
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
                ) {
                    Text(stringResource(R.string.devmode_regen_token), maxLines = 1)
                }
            }
        }
        devModeStatus?.let { msg ->
            Text(
                text = msg,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = rhythm.bodySize,
                modifier = Modifier.padding(top = rhythm.formGap)
            )
        }
        Spacer(modifier = Modifier.height(rhythm.groupGap))
        SlateDivider()
        Spacer(modifier = Modifier.height(rhythm.tightGap))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { devToolsExpanded = !devToolsExpanded }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Developer tools",
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (devToolsExpanded) "Hide" else "Show",
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (devToolsExpanded) {
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            Text(
                text = "Manual self-tests for overlays, dialogs, notifications, memory, and rate limits. Never auto-run.",
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            OutlinedButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    showDevTester = true
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 40.dp)
            ) {
                Text("Open Developer Tester", maxLines = 1)
            }
        }
    }

    if (showDevTester) {
        DevTesterDialog(
            app = app,
            onDismiss = { showDevTester = false }
        )
    }
}
