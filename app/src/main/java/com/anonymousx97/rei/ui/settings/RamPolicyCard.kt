package com.anonymousx97.rei.ui.settings

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.RamPolicy
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateTextField
import java.util.Locale

@Composable
internal fun RamPolicyCard(
    app: ReiApp,
    managedRamBytes: Long,
    clearOnLock: Boolean,
    onClearOnLockChange: (Boolean) -> Unit,
    onRamSaved: () -> Unit,
    border: BorderStroke
) {
    val haptic = LocalHapticFeedback.current
    val rhythm = LocalSlateRhythm.current

    var maxRamText by remember { mutableStateOf(app.ramPolicy.getMaxRamMb().toString()) }
    var thresholdText by remember { mutableStateOf(app.ramPolicy.getLargeThresholdMb().toString()) }
    var ramStatus by remember { mutableStateOf<String?>(null) }
    var ramIsError by remember { mutableStateOf(false) }
    val ramSavedMsg = stringResource(R.string.ram_saved)
    val ramInvalidMsg = stringResource(R.string.ram_error_invalid)

    SlateCard(border = border) {
        Text(
            text = stringResource(R.string.ram_title),
            fontSize = rhythm.emphasisSize,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(rhythm.tightGap))
        val usedMb = String.format(Locale.US, "%.2f MB", managedRamBytes / RamPolicy.BYTES_PER_MB.toDouble())
        Text(
            text = stringResource(
                R.string.ram_usage_desc,
                usedMb,
                app.ramPolicy.getMaxRamMb(),
                app.ramPolicy.safeCeilingMb
            ),
            fontSize = rhythm.bodySize,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(rhythm.formGap))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SlateTextField(
                value = maxRamText,
                onValueChange = { maxRamText = it; ramStatus = null },
                label = { Text(stringResource(R.string.ram_max_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            SlateTextField(
                value = thresholdText,
                onValueChange = { thresholdText = it; ramStatus = null },
                label = { Text(stringResource(R.string.ram_threshold_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(rhythm.formGap))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.ram_clear_on_lock_title),
                    fontSize = rhythm.bodySize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.ram_clear_on_lock_desc),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = clearOnLock,
                onCheckedChange = { next ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClearOnLockChange(next)
                    app.ramPolicy.setClearOnLockEnabled(next)
                }
            )
        }
        Spacer(modifier = Modifier.height(rhythm.formGap))
        Button(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val parsedMax = maxRamText.trim().toIntOrNull()
                val parsedThresh = thresholdText.trim().toIntOrNull()
                if (parsedMax == null || parsedThresh == null || parsedMax <= 0 || parsedThresh <= 0) {
                    ramStatus = ramInvalidMsg
                    ramIsError = true
                } else {
                    app.ramPolicy.setMaxRamMb(parsedMax)
                    app.ramPolicy.setLargeThresholdMb(parsedThresh)
                    maxRamText = app.ramPolicy.getMaxRamMb().toString()
                    thresholdText = app.ramPolicy.getLargeThresholdMb().toString()
                    onRamSaved()
                    ramStatus = ramSavedMsg
                    ramIsError = false
                }
            },
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
        ) {
            Text(stringResource(R.string.ram_save))
        }
        ramStatus?.let { msg ->
            Text(
                text = msg,
                color = if (ramIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                fontSize = rhythm.bodySize,
                modifier = Modifier.padding(top = rhythm.formGap)
            )
        }
    }
}
