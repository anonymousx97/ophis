package com.anonymousx97.rei.ui.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateDivider

@Composable
internal fun PermissionsSettingsCard(
    storageGranted: Boolean,
    writeSettingsGranted: Boolean,
    dndAccessGranted: Boolean,
    notifAccessGranted: Boolean,
    mediaImeEnabled: Boolean,
    overlayGranted: Boolean,
    storagePermLauncher: ActivityResultLauncher<String>,
    border: BorderStroke
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val rhythm = LocalSlateRhythm.current

    SlateCard(border = border) {
        Text(
            text = "Permissions",
            fontSize = rhythm.emphasisSize,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(rhythm.formGap))
        PermissionRow(
            title = stringResource(R.string.storage_title),
            desc = stringResource(
                if (storageGranted) R.string.storage_desc_granted else R.string.storage_desc_denied
            ),
            granted = storageGranted,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    } catch (_: Exception) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } else {
                    storagePermLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                }
            }
        )
        Spacer(modifier = Modifier.height(rhythm.formGap))
        SlateDivider()
        Spacer(modifier = Modifier.height(rhythm.formGap))
        PermissionRow(
            title = stringResource(R.string.settings_write_settings_title),
            desc = stringResource(R.string.settings_write_settings_desc),
            granted = writeSettingsGranted,
            onClick = {
                try {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                } catch (_: Exception) {
                }
            }
        )
        Spacer(modifier = Modifier.height(rhythm.formGap))
        SlateDivider()
        Spacer(modifier = Modifier.height(rhythm.formGap))
        PermissionRow(
            title = stringResource(R.string.settings_dnd_access_title),
            desc = stringResource(R.string.settings_dnd_access_desc),
            granted = dndAccessGranted,
            onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                } catch (_: Exception) {
                }
            }
        )
        Spacer(modifier = Modifier.height(rhythm.formGap))
        SlateDivider()
        Spacer(modifier = Modifier.height(rhythm.formGap))
        PermissionRow(
            title = stringResource(R.string.settings_notif_access_title),
            desc = stringResource(R.string.settings_notif_access_desc),
            granted = notifAccessGranted,
            onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                }
            }
        )
        Spacer(modifier = Modifier.height(rhythm.formGap))
        SlateDivider()
        Spacer(modifier = Modifier.height(rhythm.formGap))
        PermissionRow(
            title = stringResource(R.string.settings_media_ime_title),
            desc = stringResource(R.string.settings_media_ime_desc),
            granted = mediaImeEnabled,
            onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                } catch (_: Exception) {
                }
            }
        )
        Spacer(modifier = Modifier.height(rhythm.formGap))
        SlateDivider()
        Spacer(modifier = Modifier.height(rhythm.formGap))
        PermissionRow(
            title = stringResource(R.string.settings_overlay_perm_title),
            desc = stringResource(R.string.settings_overlay_perm_desc),
            granted = overlayGranted,
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
            }
        )
    }
}

@Composable
private fun PermissionRow(
    title: String,
    desc: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = rhythm.bodySize,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = desc,
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        OutlinedButton(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.heightIn(min = 40.dp)
        ) {
            Text(
                stringResource(if (granted) R.string.settings_perm_granted else R.string.settings_perm_grant),
                maxLines = 1
            )
        }
    }
}
