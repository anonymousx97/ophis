package com.anonymousx97.rei.ui.modules

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.module.InstalledModule
import com.anonymousx97.rei.module.ModuleLimits
import com.anonymousx97.rei.module.ModuleOverride
import com.anonymousx97.rei.ui.components.AppEntry
import com.anonymousx97.rei.ui.components.AppPickerDialog
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.components.SlateTextField
import com.anonymousx97.rei.ui.components.loadAppEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class BuiltinPolicyDraft(
    val global: Boolean,
    val followAllowlist: Boolean,
    val apps: Set<String>
)

@Composable
internal fun ModuleOverrideDialog(
    module: InstalledModule,
    globalPrefix: String,
    securityGuard: SecurityGuard,
    onSave: (ModuleOverride?, BuiltinPolicyDraft?) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val rhythm = LocalSlateRhythm.current
    val header = module.header
    val existing = module.override

    var draftApps by remember(module.effective.id) { mutableStateOf(existing?.apps) }
    var triggersText by remember(module.effective.id) {
        mutableStateOf((existing?.triggers ?: header.triggers).joinToString(" "))
    }
    var rateLimitText by remember(module.effective.id) {
        mutableStateOf(existing?.maxActionsPerMin?.toString() ?: "")
    }
    var builtinGlobal by remember(module.effective.id) {
        mutableStateOf(module.isBuiltin && securityGuard.isBuiltInGlobal(header.id))
    }
    var builtinFollowAllowlist by remember(module.effective.id) {
        mutableStateOf(!module.isBuiltin || securityGuard.isBuiltInFollowAllowlist(header.id))
    }
    var builtinApps by remember(module.effective.id) {
        mutableStateOf(if (module.isBuiltin) securityGuard.getBuiltInApps(header.id) else emptySet())
    }
    var advancedExpanded by remember(module.effective.id) { mutableStateOf(false) }
    val advancedChevronRotation by animateFloatAsState(
        targetValue = if (advancedExpanded) 180f else 0f,
        animationSpec = tween(200),
        label = "adv_chevron"
    )
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var showAppsPicker by remember { mutableStateOf(false) }
    var showBuiltinAppsPicker by remember { mutableStateOf(false) }
    var pickerApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var pickerLoading by remember { mutableStateOf(false) }
    var builtinPickerApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var builtinPickerLoading by remember { mutableStateOf(false) }

    LaunchedEffect(showAppsPicker) {
        if (showAppsPicker) {
            pickerLoading = true
            val selected = draftApps ?: header.apps
            val pool = securityGuard.getAllowedApps()
            pickerApps = withContext(Dispatchers.IO) { loadAppEntries(context, selected, allowedPool = pool) }
            pickerLoading = false
        }
    }

    LaunchedEffect(showBuiltinAppsPicker) {
        if (showBuiltinAppsPicker) {
            builtinPickerLoading = true
            val selected = builtinApps
            builtinPickerApps = withContext(Dispatchers.IO) { loadAppEntries(context, selected, allowedPool = null) }
            builtinPickerLoading = false
        }
    }

    val invalidTriggersMsg = stringResource(R.string.modules_error_triggers)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.modules_edit_title, header.name)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.modules_edit_apps_label),
                    fontSize = rhythm.bodySize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                val effectiveAppsPreview = draftApps ?: header.apps
                Text(
                    text = when {
                        draftApps == null && header.apps.isEmpty() -> stringResource(R.string.modules_apps_all_allowlisted)
                        draftApps == null -> stringResource(R.string.modules_apps_inherited_count, header.apps.size)
                        effectiveAppsPreview.isEmpty() -> stringResource(R.string.modules_apps_all_allowlisted)
                        else -> stringResource(R.string.modules_apps_count, effectiveAppsPreview.size)
                    },
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        showAppsPicker = true
                    }) { Text(stringResource(R.string.builtin_apps_action)) }
                    if (draftApps != null) {
                        TextButton(onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            draftApps = null
                        }) { Text(stringResource(R.string.modules_inherit_header)) }
                    }
                }

                Spacer(modifier = Modifier.height(rhythm.formGap))
                SlateTextField(
                    value = triggersText,
                    onValueChange = { triggersText = it.take(64); errorMsg = null },
                    label = { Text(stringResource(R.string.modules_edit_triggers_label)) },
                    placeholder = { Text(globalPrefix) },
                    singleLine = true
                )
                Text(
                    text = stringResource(R.string.modules_edit_triggers_hint, globalPrefix),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(rhythm.formGap))
                SlateTextField(
                    value = rateLimitText,
                    onValueChange = { raw ->
                        rateLimitText = raw.filter { it.isDigit() }.take(3)
                        errorMsg = null
                    },
                    label = { Text("Action rate limit (per min)") },
                    placeholder = { Text(ModuleLimits.DEFAULT_MAX_ACTIONS_PER_MIN.toString()) },
                    singleLine = true
                )
                Text(
                    text = "Default: ${ModuleLimits.DEFAULT_MAX_ACTIONS_PER_MIN} · 0 = unlimited · max ${ModuleLimits.MAX_ACTIONS_PER_MIN_CAP}",
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (module.isBuiltin) {
                    Spacer(modifier = Modifier.height(rhythm.groupGap))
                    SlateDivider()
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(interactionSource = null, indication = null) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                advancedExpanded = !advancedExpanded
                            }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.modules_advanced_title),
                            fontSize = rhythm.bodySize,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.graphicsLayer { rotationZ = advancedChevronRotation }
                        )
                    }
                    AnimatedVisibility(
                        visible = advancedExpanded,
                        enter = expandVertically(tween(200)) + fadeIn(tween(150)),
                        exit = shrinkVertically(tween(200)) + fadeOut(tween(120))
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(top = rhythm.tightGap)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = stringResource(R.string.builtin_global_label),
                                        fontSize = rhythm.bodySize,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = stringResource(R.string.modules_advanced_global_desc),
                                        fontSize = rhythm.captionSize,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = builtinGlobal,
                                    onCheckedChange = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        builtinGlobal = it
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(rhythm.formGap))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = stringResource(R.string.modules_advanced_follow_title),
                                        fontSize = rhythm.bodySize,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = when {
                                            builtinFollowAllowlist -> stringResource(R.string.builtins_scope_follow)
                                            builtinApps.isEmpty() -> stringResource(R.string.builtins_scope_custom_empty)
                                            else -> stringResource(R.string.builtins_scope_custom_count, builtinApps.size)
                                        },
                                        fontSize = rhythm.captionSize,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = builtinFollowAllowlist,
                                    enabled = !builtinGlobal,
                                    onCheckedChange = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        builtinFollowAllowlist = it
                                    }
                                )
                            }
                            if (!builtinGlobal && !builtinFollowAllowlist) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (builtinApps.isEmpty()) stringResource(R.string.builtins_apps_empty_hint)
                                        else stringResource(R.string.builtin_apps_count, builtinApps.size),
                                        fontSize = rhythm.captionSize,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    TextButton(onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        showBuiltinAppsPicker = true
                                    }) { Text(stringResource(R.string.builtin_apps_action)) }
                                }
                            }
                        }
                    }
                }

                errorMsg?.let { msg ->
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Text(text = msg, fontSize = rhythm.bodySize, color = MaterialTheme.colorScheme.error)
                }

                val hasBuiltinPolicy = module.isBuiltin && (builtinGlobal || !builtinFollowAllowlist || builtinApps.isNotEmpty())
                if ((existing != null && !existing.isEmpty()) || hasBuiltinPolicy) {
                    Spacer(modifier = Modifier.height(rhythm.formGap))
                    TextButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onReset()
                    }) {
                        Text(stringResource(R.string.modules_reset_overrides), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val tokens = triggersText.trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
                if (tokens.size > ModuleLimits.MAX_TRIGGERS || tokens.any { !ModuleLimits.isValidTriggerPrefix(it) }) {
                    errorMsg = invalidTriggersMsg
                    return@TextButton
                }
                val parsedLimit = if (rateLimitText.isBlank()) {
                    null
                } else {
                    val v = rateLimitText.toIntOrNull()
                    if (v == null || v !in 0..ModuleLimits.MAX_ACTIONS_PER_MIN_CAP) {
                        errorMsg = "Rate limit must be 0–${ModuleLimits.MAX_ACTIONS_PER_MIN_CAP} (0 = unlimited)"
                        return@TextButton
                    }
                    v
                }
                val nextTriggers = if (tokens == header.triggers && existing?.triggers == null) null else tokens
                val merged = ModuleOverride(
                    enabled = existing?.enabled,
                    apps = draftApps,
                    triggers = nextTriggers,
                    maxActionsPerMin = parsedLimit
                ).takeUnless { it.isEmpty() }
                val builtinPolicy = if (module.isBuiltin) {
                    BuiltinPolicyDraft(global = builtinGlobal, followAllowlist = builtinFollowAllowlist, apps = builtinApps)
                } else null
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onSave(merged, builtinPolicy)
            }) { Text(stringResource(R.string.modules_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.commands_cancel)) }
        }
    )

    if (showBuiltinAppsPicker) {
        AppPickerDialog(
            title = stringResource(R.string.modules_advanced_apps_title, header.name),
            apps = builtinPickerApps,
            loading = builtinPickerLoading,
            selectedPackages = builtinApps,
            unavailableLabel = stringResource(R.string.allowlist_uninstalled),
            confirmSelectAllThreshold = 1,
            onToggle = { pkg, selected -> builtinApps = if (selected) builtinApps + pkg else builtinApps - pkg },
            onSetSelected = { updated -> builtinApps = updated },
            onDismiss = { showBuiltinAppsPicker = false }
        )
    }

    if (showAppsPicker) {
        AppPickerDialog(
            title = stringResource(R.string.modules_edit_apps_label),
            apps = pickerApps,
            loading = pickerLoading,
            selectedPackages = draftApps ?: header.apps,
            unavailableLabel = stringResource(R.string.allowlist_uninstalled),
            emptyMessage = stringResource(R.string.modules_apps_pool_empty),
            onToggle = { pkg, selected ->
                val base = (draftApps ?: header.apps).toMutableSet()
                if (selected) base.add(pkg) else base.remove(pkg)
                draftApps = base
            },
            onSetSelected = { updated -> draftApps = updated },
            onDismiss = { showAppsPicker = false }
        )
    }
}
