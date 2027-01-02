package com.anonymousx97.rei.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.CommandManager
import com.anonymousx97.rei.module.ModuleLimits
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.components.SlateTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
internal fun TriggersSettingsCard(
    app: ReiApp,
    commandManager: CommandManager,
    border: BorderStroke
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val rhythm = LocalSlateRhythm.current

    var appliedPrefixes by remember { mutableStateOf(commandManager.getTriggerPrefixes()) }
    val appliedPrimary = appliedPrefixes.firstOrNull() ?: CommandManager.DEFAULT_PREFIX
    var triggerPrefix by remember { mutableStateOf(appliedPrimary) }
    var prefixError by remember { mutableStateOf<String?>(null) }
    var prefixAppliedStatus by remember { mutableStateOf<String?>(null) }

    val prefixErrorLength = stringResource(R.string.settings_prefix_error_length)
    val prefixErrorAlphanumeric = stringResource(R.string.settings_prefix_error_alphanumeric)

    var appliedClosing by remember { mutableStateOf(commandManager.getClosingTrigger()) }
    var closingTrigger by remember { mutableStateOf(appliedClosing) }
    var closingError by remember { mutableStateOf<String?>(null) }
    var closingAppliedStatus by remember { mutableStateOf<String?>(null) }
    val closingErrorEmpty = stringResource(R.string.settings_closing_trigger_error_empty)
    val closingErrorWhitespace = stringResource(R.string.settings_closing_trigger_error_whitespace)

    SlateCard(border = border) {
        Text(
            text = stringResource(R.string.settings_triggers_title),
            fontSize = rhythm.emphasisSize,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(rhythm.groupGap))
        val hasUnsavedPrefixChanges = triggerPrefix.trim() != appliedPrimary
        val primaryDisplay = triggerPrefix.trim().ifEmpty { appliedPrimary }
        Text(
            text = stringResource(R.string.settings_trigger_prefix_title),
            fontSize = rhythm.bodySize,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(rhythm.tightGap))
        Text(
            text = stringResource(R.string.settings_trigger_prefix_desc, primaryDisplay),
            fontSize = rhythm.captionSize,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(rhythm.groupGap))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SlateTextField(
                value = triggerPrefix,
                onValueChange = { input ->
                    triggerPrefix = input
                    prefixError = if (input.trim().any { it.isWhitespace() }) closingErrorWhitespace else null
                    prefixAppliedStatus = null
                },
                isError = prefixError != null,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    val candidate = triggerPrefix.trim()
                    prefixError = when {
                        candidate.isEmpty() -> prefixErrorLength
                        candidate.any { it.isWhitespace() } -> closingErrorWhitespace
                        candidate.any { it.isLetterOrDigit() } -> prefixErrorAlphanumeric
                        !ModuleLimits.isValidTriggerPrefix(candidate) ->
                            "Must be 1-${ModuleLimits.MAX_TRIGGER_PREFIX_LENGTH} symbols"
                        else -> null
                    }
                    if (prefixError == null) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val single = listOf(candidate)
                        if (commandManager.setTriggerPrefixes(single)) {
                            appliedPrefixes = single
                            triggerPrefix = candidate
                            prefixAppliedStatus = "Applied: $candidate"
                            scope.launch(Dispatchers.IO) {
                                app.moduleRuntime.updateGlobalPrefixes(single)
                            }
                        } else {
                            prefixError = "Must be 1-${ModuleLimits.MAX_TRIGGER_PREFIX_LENGTH} symbols"
                        }
                    }
                },
                enabled = hasUnsavedPrefixChanges || prefixError != null,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Apply")
            }
        }
        prefixError?.let { msg ->
            Text(
                text = msg,
                color = MaterialTheme.colorScheme.error,
                fontSize = rhythm.bodySize,
                modifier = Modifier.padding(top = rhythm.formGap)
            )
        }
        prefixAppliedStatus?.let { msg ->
            Text(
                text = msg,
                color = MaterialTheme.colorScheme.primary,
                fontSize = rhythm.captionSize,
                modifier = Modifier.padding(top = rhythm.formGap)
            )
        }
        Spacer(modifier = Modifier.height(rhythm.groupGap))
        SlateDivider()
        Spacer(modifier = Modifier.height(rhythm.groupGap))
        val hasUnsavedClosingChanges = closingTrigger.trim() != appliedClosing
        Text(
            text = stringResource(R.string.settings_closing_trigger_toggle),
            fontSize = rhythm.bodySize,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(rhythm.tightGap))
        Text(
            text = stringResource(R.string.settings_closing_trigger_desc),
            fontSize = rhythm.captionSize,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(rhythm.formGap))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SlateTextField(
                value = closingTrigger,
                onValueChange = { input ->
                    closingTrigger = input
                    closingError = if (input.trim().any { it.isWhitespace() }) closingErrorWhitespace else null
                    closingAppliedStatus = null
                },
                isError = closingError != null,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    val candidate = closingTrigger.trim()
                    closingError = when {
                        candidate.isEmpty() -> closingErrorEmpty
                        candidate.any { it.isWhitespace() } -> closingErrorWhitespace
                        candidate.any { it.isLetterOrDigit() } -> prefixErrorAlphanumeric
                        !ModuleLimits.isValidTriggerPrefix(candidate) ->
                            "Must be 1-${ModuleLimits.MAX_TRIGGER_PREFIX_LENGTH} symbols"
                        else -> null
                    }
                    if (closingError == null) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (commandManager.setClosingTrigger(candidate)) {
                            appliedClosing = candidate
                            closingTrigger = candidate
                            closingAppliedStatus = "Applied: $candidate"
                            scope.launch(Dispatchers.IO) {
                                app.moduleRuntime.updateGlobalClosingTrigger(candidate)
                            }
                        } else {
                            closingError = "Must be 1-${ModuleLimits.MAX_TRIGGER_PREFIX_LENGTH} symbols"
                        }
                    }
                },
                enabled = hasUnsavedClosingChanges || closingError != null,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Apply")
            }
        }
        closingError?.let { msg ->
            Text(
                text = msg,
                color = MaterialTheme.colorScheme.error,
                fontSize = rhythm.bodySize,
                modifier = Modifier.padding(top = rhythm.formGap)
            )
        }
        closingAppliedStatus?.let { msg ->
            Text(
                text = msg,
                color = MaterialTheme.colorScheme.primary,
                fontSize = rhythm.captionSize,
                modifier = Modifier.padding(top = rhythm.formGap)
            )
        }
    }
}
