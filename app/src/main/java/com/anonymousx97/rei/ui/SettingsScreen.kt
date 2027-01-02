package com.anonymousx97.rei.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.anonymousx97.rei.BuildConfig
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.CommandManager
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.service.MediaImeService
import com.anonymousx97.rei.service.MediaNotificationListener
import com.anonymousx97.rei.service.OverlayWindowSupport
import com.anonymousx97.rei.storage.ConfinedStorage
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.ScreenTitle
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.settings.BackupCard
import com.anonymousx97.rei.ui.settings.DeveloperSettingsCard
import com.anonymousx97.rei.ui.settings.PermissionsSettingsCard
import com.anonymousx97.rei.ui.settings.PythonDepsCard
import com.anonymousx97.rei.ui.settings.RamPolicyCard
import com.anonymousx97.rei.ui.settings.TriggersSettingsCard

@Composable
fun SettingsScreen(app: ReiApp, commandManager: CommandManager, securityGuard: SecurityGuard) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val uriHandler = LocalUriHandler.current

    var clearOnLock by remember { mutableStateOf(app.ramPolicy.isClearOnLockEnabled()) }
    var managedRamBytes by remember { mutableLongStateOf(app.currentManagedRamBytes()) }
    var dumpHelperEnabled by remember { mutableStateOf(app.isDumpHelperNotifEnabled()) }
    var deferredNotifsEnabled by remember { mutableStateOf(securityGuard.isDeferredNotificationsEnabled()) }

    var devModeEnabled by remember { mutableStateOf(app.devModeConfig.isEnabled()) }
    var devModePort by remember { mutableIntStateOf(app.activeDevModePort() ?: app.devModeConfig.getPort()) }

    var storageGranted by remember { mutableStateOf(ConfinedStorage.hasStoragePermission(context)) }
    var writeSettingsGranted by remember { mutableStateOf(app.deviceController.canWriteSettings()) }
    var dndAccessGranted by remember { mutableStateOf(app.deviceController.hasDndAccess()) }
    var notifAccessGranted by remember { mutableStateOf(MediaNotificationListener.hasNotificationAccess(context)) }
    var mediaImeEnabled by remember { mutableStateOf(MediaImeService.isImeEnabled(context)) }
    var overlayGranted by remember { mutableStateOf(OverlayWindowSupport.canDrawOverlays(context)) }
    val storagePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        storageGranted = granted || ConfinedStorage.hasStoragePermission(context)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            managedRamBytes = app.currentManagedRamBytes()
            clearOnLock = app.ramPolicy.isClearOnLockEnabled()
            dumpHelperEnabled = app.isDumpHelperNotifEnabled()
            deferredNotifsEnabled = securityGuard.isDeferredNotificationsEnabled()
            devModeEnabled = app.devModeConfig.isEnabled()
            devModePort = app.activeDevModePort() ?: app.devModeConfig.getPort()
            storageGranted = ConfinedStorage.hasStoragePermission(context)
            writeSettingsGranted = app.deviceController.canWriteSettings()
            dndAccessGranted = app.deviceController.hasDndAccess()
            notifAccessGranted = MediaNotificationListener.hasNotificationAccess(context)
            mediaImeEnabled = MediaImeService.isImeEnabled(context)
            overlayGranted = OverlayWindowSupport.canDrawOverlays(context)
        }
    }

    val rhythm = LocalSlateRhythm.current
    val sectionBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .padding(horizontal = rhythm.screenPaddingH, vertical = rhythm.screenPaddingV)
        ) {
            ScreenTitle(stringResource(R.string.settings_title))

            TriggersSettingsCard(app = app, commandManager = commandManager, border = sectionBorder)
            Spacer(modifier = Modifier.height(rhythm.cardGap))

            BackupCard(
                app = app,
                commandManager = commandManager,
                securityGuard = securityGuard,
                border = sectionBorder
            )
            Spacer(modifier = Modifier.height(rhythm.cardGap))

            // Notification helpers (copy/clear logs & dumps moved to Console tab)
            SlateCard(border = sectionBorder) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(R.string.dump_notif_toggle_title),
                            fontSize = rhythm.bodySize,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.dump_notif_toggle_desc),
                            fontSize = rhythm.captionSize,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = dumpHelperEnabled,
                        onCheckedChange = { next ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            dumpHelperEnabled = next
                            app.setDumpHelperNotifEnabled(next)
                        }
                    )
                }
                Spacer(modifier = Modifier.height(rhythm.groupGap))
                SlateDivider()
                Spacer(modifier = Modifier.height(rhythm.groupGap))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(R.string.settings_deferred_notif_title),
                            fontSize = rhythm.bodySize,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.settings_deferred_notif_desc),
                            fontSize = rhythm.captionSize,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = deferredNotifsEnabled,
                        onCheckedChange = { next ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            deferredNotifsEnabled = next
                            securityGuard.setDeferredNotificationsEnabled(next)
                        }
                    )
                }
            }
            Spacer(modifier = Modifier.height(rhythm.cardGap))

            RamPolicyCard(
                app = app,
                managedRamBytes = managedRamBytes,
                clearOnLock = clearOnLock,
                onClearOnLockChange = { clearOnLock = it },
                onRamSaved = { managedRamBytes = app.currentManagedRamBytes() },
                border = sectionBorder
            )
            Spacer(modifier = Modifier.height(rhythm.cardGap))

            PermissionsSettingsCard(
                storageGranted = storageGranted,
                writeSettingsGranted = writeSettingsGranted,
                dndAccessGranted = dndAccessGranted,
                notifAccessGranted = notifAccessGranted,
                mediaImeEnabled = mediaImeEnabled,
                overlayGranted = overlayGranted,
                storagePermLauncher = storagePermLauncher,
                border = sectionBorder
            )
            Spacer(modifier = Modifier.height(rhythm.cardGap))

            PythonDepsCard(app = app, border = sectionBorder)
            Spacer(modifier = Modifier.height(rhythm.cardGap))

            DeveloperSettingsCard(
                app = app,
                devModeEnabled = devModeEnabled,
                devModePort = devModePort,
                onDevModeStateChanged = { enabled, port ->
                    devModeEnabled = enabled
                    devModePort = port
                },
                border = sectionBorder
            )
            Spacer(modifier = Modifier.height(rhythm.cardGap))

            // About
            SlateCard(border = sectionBorder) {
                Text(
                    text = stringResource(R.string.app_name) + " v" + BuildConfig.VERSION_NAME,
                    fontSize = rhythm.emphasisSize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(rhythm.groupGap))
                SlateDivider()
                Spacer(modifier = Modifier.height(rhythm.groupGap))
                Text(
                    text = stringResource(R.string.settings_made_by),
                    fontSize = rhythm.bodySize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                Text(
                    text = stringResource(R.string.settings_github),
                    fontSize = rhythm.bodySize,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(interactionSource = null, indication = null) {
                        uriHandler.openUri("https://github.com/anonymousx97/rei")
                    }
                )
            }
        }
    }
}
