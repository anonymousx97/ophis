package com.anonymousx97.ophis.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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
import com.anonymousx97.ophis.BuildConfig
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.manager.DumpBuffer
import com.anonymousx97.ophis.manager.LogBuffer
import com.anonymousx97.ophis.manager.RamPolicy
import com.anonymousx97.ophis.manager.SecurityGuard
import com.anonymousx97.ophis.mem.readStreamBoundedBytes
import com.anonymousx97.ophis.module.ModuleLimits
import com.anonymousx97.ophis.service.MediaImeService
import com.anonymousx97.ophis.service.MediaNotificationListener
import com.anonymousx97.ophis.service.assistant.setClipboardText
import com.anonymousx97.ophis.storage.ConfinedStorage
import com.anonymousx97.ophis.ui.components.AppEntry
import com.anonymousx97.ophis.ui.components.AppPickerDialog
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm
import com.anonymousx97.ophis.ui.components.ScreenTitle
import com.anonymousx97.ophis.ui.components.SlateCard
import com.anonymousx97.ophis.ui.components.SlateDivider
import com.anonymousx97.ophis.ui.components.SlateTextField
import com.anonymousx97.ophis.ui.components.loadAppEntries
import com.anonymousx97.ophis.ui.settings.PythonDepsCard
import java.io.InputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(app: OphisApp, commandManager: CommandManager, securityGuard: SecurityGuard) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()

    var appliedPrefixes by remember { mutableStateOf(commandManager.getTriggerPrefixes()) }
    var triggerPrefix by remember { mutableStateOf(appliedPrefixes.joinToString(" ")) }
    var prefixError by remember { mutableStateOf<String?>(null) }
    var prefixAppliedStatus by remember { mutableStateOf<String?>(null) }

    val prefixErrorLength = stringResource(R.string.settings_prefix_error_length)
    val prefixErrorWhitespace = stringResource(R.string.settings_prefix_error_whitespace)
    val prefixErrorAlphanumeric = stringResource(R.string.settings_prefix_error_alphanumeric)

    var showClosingTrigger by remember { mutableStateOf(false) }
    var appliedClosing by remember { mutableStateOf(commandManager.getClosingTrigger()) }
    var closingTrigger by remember { mutableStateOf(appliedClosing) }
    var closingError by remember { mutableStateOf<String?>(null) }
    var closingAppliedStatus by remember { mutableStateOf<String?>(null) }
    val closingErrorEmpty = stringResource(R.string.settings_closing_trigger_error_empty)
    val closingErrorWhitespace = stringResource(R.string.settings_closing_trigger_error_whitespace)

    var backupMessage by remember { mutableStateOf<String?>(null) }
    var backupSuccess by remember { mutableStateOf(false) }
    var showImportConfirm by remember { mutableStateOf(false) }

    val exportSuccessMsg = stringResource(R.string.backup_export_success)
    val exportErrorMsg = stringResource(R.string.backup_export_error)
    val importSuccessMsg = stringResource(R.string.backup_import_success)
    val importErrorMsg = stringResource(R.string.backup_import_error)

    var logCount by remember { mutableIntStateOf(LogBuffer.size()) }
    var logStatus by remember { mutableStateOf<String?>(null) }
    val logsCopiedTemplate = stringResource(R.string.logs_copied)
    val logsEmptyMsg = stringResource(R.string.logs_empty)
    val logsClearedMsg = stringResource(R.string.logs_cleared)

    var dumpCount by remember { mutableIntStateOf(DumpBuffer.size()) }
    var dumpStatus by remember { mutableStateOf<String?>(null) }
    val dumpsCopiedTemplate = stringResource(R.string.dumps_copied)
    val dumpsEmptyMsg = stringResource(R.string.dumps_empty)
    val dumpsClearedMsg = stringResource(R.string.dumps_cleared)

    var maxRamText by remember { mutableStateOf(app.ramPolicy.getMaxRamMb().toString()) }
    var thresholdText by remember { mutableStateOf(app.ramPolicy.getLargeThresholdMb().toString()) }
    var clearOnLock by remember { mutableStateOf(app.ramPolicy.isClearOnLockEnabled()) }
    var managedRamBytes by remember { mutableLongStateOf(app.currentManagedRamBytes()) }
    var ramStatus by remember { mutableStateOf<String?>(null) }
    var ramIsError by remember { mutableStateOf(false) }
    val ramSavedMsg = stringResource(R.string.ram_saved)
    val ramInvalidMsg = stringResource(R.string.ram_error_invalid)

    var dumpHelperEnabled by remember { mutableStateOf(app.isDumpHelperNotifEnabled()) }
    var deferredNotifsEnabled by remember { mutableStateOf(securityGuard.isDeferredNotificationsEnabled()) }

    var devModeEnabled by remember { mutableStateOf(app.devModeConfig.isEnabled()) }
    var devModePort by remember { mutableIntStateOf(app.activeDevModePort() ?: app.devModeConfig.getPort()) }
    var devModeStatus by remember { mutableStateOf<String?>(null) }
    val devTokenCopiedMsg = stringResource(R.string.devmode_token_copied)
    val devTokenRegenMsg = stringResource(R.string.devmode_token_regenerated)

    var storageGranted by remember { mutableStateOf(ConfinedStorage.hasStoragePermission(context)) }
    var writeSettingsGranted by remember { mutableStateOf(app.deviceController.canWriteSettings()) }
    var dndAccessGranted by remember { mutableStateOf(app.deviceController.hasDndAccess()) }
    var notifAccessGranted by remember { mutableStateOf(MediaNotificationListener.hasNotificationAccess(context)) }
    var mediaImeEnabled by remember { mutableStateOf(MediaImeService.isImeEnabled(context)) }
    val storagePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        storageGranted = granted || ConfinedStorage.hasStoragePermission(context)
    }



    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            logCount = LogBuffer.size()
            dumpCount = DumpBuffer.size()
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
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(it)?.use { os ->
                            os.write(commandManager.exportCommands().toByteArray())
                        }
                    }
                    backupMessage = exportSuccessMsg
                    backupSuccess = true
                } catch (_: Exception) {
                    backupMessage = exportErrorMsg
                    backupSuccess = false
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            scope.launch {
                try {
                    val json = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(it)?.use { stream ->
                            readBoundedUtf8(stream)
                        }
                    }
                    if (json != null && commandManager.importCommands(json)) {
                        backupMessage = importSuccessMsg
                        backupSuccess = true
                    } else {
                        backupMessage = importErrorMsg
                        backupSuccess = false
                    }
                } catch (_: Exception) {
                    backupMessage = importErrorMsg
                    backupSuccess = false
                }
            }
        }
    }

    val rhythm = LocalSlateRhythm.current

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
            .graphicsLayer { }
            .padding(horizontal = rhythm.screenPaddingH, vertical = rhythm.screenPaddingV)
    ) {
        ScreenTitle(stringResource(R.string.settings_title))

        // Trigger Prefix
        SlateCard {
            val parsedPrefixes = remember(triggerPrefix) { CommandManager.parseTriggerPrefixes(triggerPrefix) }
            val hasUnsavedPrefixChanges = parsedPrefixes != appliedPrefixes
            val primaryDisplay = parsedPrefixes.firstOrNull() ?: appliedPrefixes.firstOrNull() ?: CommandManager.DEFAULT_PREFIX
            Text(
                text = stringResource(R.string.settings_trigger_prefix_desc, primaryDisplay),
                fontSize = rhythm.bodySize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Text(
                text = "Combine symbols (e.g. ./ or !!) or separate multiple with spaces (e.g. . ./). Applies live.",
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
                        prefixError = null
                        prefixAppliedStatus = null
                    },
                    isError = prefixError != null,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val tokens = CommandManager.parseTriggerPrefixes(triggerPrefix)
                        prefixError = when {
                            tokens.isEmpty() -> prefixErrorLength
                            tokens.any { tok -> tok.any { it.isWhitespace() } } -> prefixErrorWhitespace
                            tokens.any { tok -> tok.any { it.isLetterOrDigit() } } -> prefixErrorAlphanumeric
                            tokens.any { !ModuleLimits.isValidTriggerPrefix(it) } ->
                                "Each trigger must be 1-${ModuleLimits.MAX_TRIGGER_PREFIX_LENGTH} symbols"
                            else -> null
                        }
                        if (prefixError == null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (commandManager.setTriggerPrefixes(tokens)) {
                                appliedPrefixes = tokens
                                triggerPrefix = tokens.joinToString(" ")
                                prefixAppliedStatus = "Applied: ${tokens.joinToString(" ")}"
                                scope.launch(Dispatchers.IO) {
                                    app.moduleRuntime.updateGlobalPrefixes(tokens)
                                }
                            } else {
                                prefixError = prefixErrorAlphanumeric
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showClosingTrigger = !showClosingTrigger }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (showClosingTrigger) {
                        "▾ ${stringResource(R.string.settings_closing_trigger_toggle)}"
                    } else {
                        "▸ ${stringResource(R.string.settings_closing_trigger_toggle)} ($appliedClosing)"
                    },
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (showClosingTrigger) {
                val hasUnsavedClosingChanges = closingTrigger.trim() != appliedClosing
                Spacer(modifier = Modifier.height(rhythm.formGap))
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
                            closingError = null
                            closingAppliedStatus = null
                        },
                        isError = closingError != null,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val trimmed = closingTrigger.trim()
                            closingError = when {
                                trimmed.isEmpty() -> closingErrorEmpty
                                trimmed.any { it.isWhitespace() } -> closingErrorWhitespace
                                trimmed.any { it.isLetterOrDigit() } -> prefixErrorAlphanumeric
                                !ModuleLimits.isValidTriggerPrefix(trimmed) ->
                                    "Must be 1-${ModuleLimits.MAX_TRIGGER_PREFIX_LENGTH} symbols"
                                else -> null
                            }
                            if (closingError == null) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (commandManager.setClosingTrigger(trimmed)) {
                                    appliedClosing = trimmed
                                    closingTrigger = trimmed
                                    closingAppliedStatus = "Applied: $trimmed"
                                    scope.launch(Dispatchers.IO) {
                                        app.moduleRuntime.updateGlobalClosingTrigger(trimmed)
                                    }
                                } else {
                                    closingError = closingErrorWhitespace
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

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // Backup
        SlateCard {
            Text(
                text = stringResource(R.string.backup_desc),
                fontSize = rhythm.bodySize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        backupMessage = null
                        exportLauncher.launch("swiftslate-commands.json")
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
                ) {
                    Text(stringResource(R.string.backup_export))
                }
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        backupMessage = null
                        showImportConfirm = true
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.widthIn(min = 120.dp).heightIn(min = 44.dp)
                ) {
                    Text(stringResource(R.string.backup_import))
                }
            }
            backupMessage?.let { msg ->
                Text(
                    text = msg,
                    color = if (backupSuccess) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                    fontSize = rhythm.bodySize,
                    modifier = Modifier.padding(top = rhythm.formGap)
                )
            }
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // Notification helpers (copy/clear logs & dumps moved to Console tab)
        SlateCard {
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

        // RAM Quotas & TTL (RAM only)
        SlateCard {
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
                    onValueChange = { maxRamText = it.filter(Char::isDigit).take(4); ramStatus = null },
                    label = { Text(stringResource(R.string.ram_max_label)) },
                    modifier = Modifier.weight(1f)
                )
                SlateTextField(
                    value = thresholdText,
                    onValueChange = { thresholdText = it.filter(Char::isDigit).take(4); ramStatus = null },
                    label = { Text(stringResource(R.string.ram_threshold_label)) },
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
                        clearOnLock = next
                        app.ramPolicy.setClearOnLockEnabled(next)
                    }
                )
            }
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val parsedMax = maxRamText.toIntOrNull()
                    val parsedThresh = thresholdText.toIntOrNull()
                    if (parsedMax == null || parsedThresh == null || parsedMax <= 0 || parsedThresh <= 0) {
                        ramStatus = ramInvalidMsg
                        ramIsError = true
                    } else {
                        app.ramPolicy.setMaxRamMb(parsedMax)
                        app.ramPolicy.setLargeThresholdMb(parsedThresh)
                        maxRamText = app.ramPolicy.getMaxRamMb().toString()
                        thresholdText = app.ramPolicy.getLargeThresholdMb().toString()
                        managedRamBytes = app.currentManagedRamBytes()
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

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // Storage Access (confined external storage helper)
        SlateCard {
            Text(
                text = stringResource(R.string.storage_title),
                fontSize = rhythm.emphasisSize,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            Text(
                text = if (storageGranted) {
                    stringResource(R.string.storage_desc_granted)
                } else {
                    stringResource(R.string.storage_desc_denied)
                },
                fontSize = rhythm.bodySize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            Button(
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
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.widthIn(min = 140.dp).heightIn(min = 44.dp)
            ) {
                Text(
                    stringResource(
                        if (storageGranted) R.string.storage_manage else R.string.storage_grant
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // Device Control Permissions (sdk.device)
        SlateCard {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_write_settings_title),
                        fontSize = rhythm.bodySize,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = stringResource(R.string.settings_write_settings_desc),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                OutlinedButton(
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
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text(
                        stringResource(
                            if (writeSettingsGranted) R.string.settings_perm_granted else R.string.settings_perm_grant
                        ),
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_dnd_access_title),
                        fontSize = rhythm.bodySize,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = stringResource(R.string.settings_dnd_access_desc),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        } catch (_: Exception) {
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text(
                        stringResource(
                            if (dndAccessGranted) R.string.settings_perm_granted else R.string.settings_perm_grant
                        ),
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_notif_access_title),
                        fontSize = rhythm.bodySize,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = stringResource(R.string.settings_notif_access_desc),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        } catch (_: Exception) {
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text(
                        stringResource(
                            if (notifAccessGranted) R.string.settings_perm_granted else R.string.settings_perm_grant
                        ),
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.height(rhythm.formGap))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_media_ime_title),
                        fontSize = rhythm.bodySize,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = stringResource(R.string.settings_media_ime_desc),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                        } catch (_: Exception) {
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text(
                        stringResource(
                            if (mediaImeEnabled) R.string.settings_perm_granted else R.string.settings_perm_grant
                        ),
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        PythonDepsCard(app = app)

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // Dev Mode loopback bridge (default OFF, 127.0.0.1 only)
        SlateCard {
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
                        devModeEnabled = next
                        devModeStatus = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                app.devModeConfig.setEnabled(next)
                                app.syncDevModeServer()
                            }
                            devModePort = app.activeDevModePort() ?: app.devModeConfig.getPort()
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
                            setClipboardText(context, "Ophis Dev Token", token, sensitive = true)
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
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // About
        SlateCard {
            Column(
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = stringResource(R.string.app_name) + " v" + BuildConfig.VERSION_NAME,
                    fontSize = rhythm.emphasisSize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.groupGap))
            Column(
                verticalArrangement = Arrangement.Center
            ) {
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
                        uriHandler.openUri("https://github.com/anonymousx97/ophis")
                    }
                )
            }
        }
    }
    }

    if (showImportConfirm) {
        AlertDialog(
            onDismissRequest = { showImportConfirm = false },
            title = { Text(stringResource(R.string.backup_import)) },
            text = { Text(stringResource(R.string.backup_import_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    showImportConfirm = false
                    importLauncher.launch(arrayOf("application/json"))
                }) { Text(stringResource(R.string.backup_import)) }
            },
            dismissButton = {
                TextButton(onClick = { showImportConfirm = false }) {
                    Text(stringResource(R.string.backup_import_cancel))
                }
            }
        )
    }
}

internal const val MAX_IMPORT_BYTES = 1_000_000

/**
 * Reads up to [maxBytes] UTF-8 bytes from [input] without buffering unbounded content into memory.
 * Returns null if the stream exceeds [maxBytes]. Strips a leading UTF-8 BOM if present.
 */
internal fun readBoundedUtf8(input: InputStream, maxBytes: Int = MAX_IMPORT_BYTES): String? =
    readStreamBoundedBytes(input, maxBytes)?.toString(Charsets.UTF_8)?.removePrefix("\uFEFF")
