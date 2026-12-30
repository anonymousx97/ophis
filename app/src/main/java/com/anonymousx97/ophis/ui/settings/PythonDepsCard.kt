package com.anonymousx97.ophis.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.module.DepInstallPlan
import com.anonymousx97.ophis.py.InstalledPackage
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm
import com.anonymousx97.ophis.ui.components.SlateCard
import com.anonymousx97.ophis.ui.components.SlateDivider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal fun normalizeReqName(raw: String): String =
    raw.substringBefore(';').substringBefore('[').substringBefore("==")
        .substringBefore(">=").trim().lowercase().replace(Regex("[-_.]+"), "-")

internal fun formatDepSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
internal fun PythonDepsCard(
    app: OphisApp,
    border: BorderStroke? = null
) {
    val haptic = LocalHapticFeedback.current
    val rhythm = LocalSlateRhythm.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var expanded by remember { mutableStateOf(false) }
    var installedDeps by remember { mutableStateOf<List<InstalledPackage>>(emptyList()) }
    var requiredByMap by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var expandedSubIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingDelete by remember { mutableStateOf<List<InstalledPackage>?>(null) }
    var showInstallDialog by remember { mutableStateOf(false) }
    var installInput by remember { mutableStateOf("") }
    var installChecking by remember { mutableStateOf(false) }
    var installBusy by remember { mutableStateOf(false) }
    var installPlan by remember { mutableStateOf<DepInstallPlan?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var usingFallbackSdk by remember { mutableStateOf(app.pythonHost.isUsingFallbackSdk()) }
    val deletedTemplate = stringResource(R.string.python_deps_deleted)

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "deps_chevron"
    )

    suspend fun refreshDeps() {
        usingFallbackSdk = app.pythonHost.isUsingFallbackSdk()
        val (pkgs, reqMap) = withContext(Dispatchers.IO) {
            val list = app.pythonHost.listInstalledPackages()
            val map = HashMap<String, MutableList<String>>()
            for (mod in app.moduleRuntime.listModules()) {
                for (rawReq in mod.effective.reqs) {
                    val key = normalizeReqName(rawReq)
                    if (key.isNotEmpty()) map.getOrPut(key) { ArrayList() }.add(mod.effective.name)
                }
            }
            list to map
        }
        installedDeps = pkgs
        requiredByMap = reqMap
        selectedIds = selectedIds.intersect(pkgs.map { it.id }.toSet())
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { refreshDeps() }
    }
    LaunchedEffect(expanded) {
        if (expanded) refreshDeps()
    }

    SlateCard(border = border) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(interactionSource = null, indication = null) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    expanded = !expanded
                }
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.python_deps_title),
                    fontSize = rhythm.emphasisSize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (installedDeps.isEmpty()) stringResource(R.string.python_deps_summary_empty)
                    else stringResource(R.string.python_deps_summary_count, installedDeps.size),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                installInput = ""
                installPlan = null
                installChecking = false
                installBusy = false
                showInstallDialog = true
            }) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.python_deps_add),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.graphicsLayer { rotationZ = chevronRotation }
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(200)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(120))
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(top = rhythm.groupGap)) {
                SlateDivider()
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                Text(
                    text = stringResource(if (usingFallbackSdk) R.string.python_sdk_fallback else R.string.python_sdk_custom),
                    fontSize = rhythm.captionSize,
                    color = if (usingFallbackSdk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                if (installedDeps.isEmpty()) {
                    Text(
                        text = stringResource(R.string.python_deps_empty_detail),
                        fontSize = rhythm.bodySize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    DepsBulkBar(
                        allSelected = selectedIds.size == installedDeps.size,
                        selectedCount = selectedIds.size,
                        onToggleSelectAll = {
                            selectedIds = if (selectedIds.size == installedDeps.size) emptySet()
                            else installedDeps.map { it.id }.toSet()
                        },
                        onDeleteSelected = { pendingDelete = installedDeps.filter { it.id in selectedIds } },
                        onDeleteAll = { pendingDelete = installedDeps }
                    )
                    val pkgByNorm = installedDeps.associateBy { normalizeReqName(it.name) }
                    val childNorms = installedDeps.flatMap { it.dependencies }.filter { it in pkgByNorm }.toSet()
                    val topLevel = installedDeps.filter { normalizeReqName(it.name) !in childNorms }.ifEmpty { installedDeps }
                    topLevel.forEachIndexed { idx, pkg ->
                        if (idx > 0) SlateDivider()
                        val subDeps = pkg.dependencies.mapNotNull { pkgByNorm[it] }.distinctBy { it.id }
                        DepPackageRow(
                            pkg = pkg,
                            checked = pkg.id in selectedIds,
                            requiredBy = requiredByMap[normalizeReqName(pkg.name)].orEmpty().distinct(),
                            subDeps = subDeps,
                            subExpanded = pkg.id in expandedSubIds,
                            onToggleChecked = {
                                selectedIds = if (pkg.id in selectedIds) selectedIds - pkg.id else selectedIds + pkg.id
                            },
                            onToggleSubDeps = {
                                expandedSubIds = if (pkg.id in expandedSubIds) expandedSubIds - pkg.id else expandedSubIds + pkg.id
                            },
                            onDelete = { pendingDelete = listOf(pkg) }
                        )
                    }
                }
                status?.let { msg ->
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Text(text = msg, fontSize = rhythm.captionSize, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (showInstallDialog) {
        InstallDepDialog(
            input = installInput,
            checking = installChecking,
            installing = installBusy,
            plan = installPlan,
            onInputChange = { installInput = it },
            onCheck = { spec ->
                installChecking = true
                scope.launch {
                    installPlan = withContext(Dispatchers.IO) { app.moduleRuntime.previewReqs(listOf(spec)) }
                    installChecking = false
                }
            },
            onInstall = { spec ->
                installBusy = true
                expanded = true
                scope.launch {
                    val (_, msg) = withContext(Dispatchers.IO) { app.moduleRuntime.installReqs(listOf(spec)) }
                    status = msg
                    installBusy = false
                    installPlan = null
                    showInstallDialog = false
                    refreshDeps()
                }
            },
            onBack = { installPlan = null },
            onDismiss = { showInstallDialog = false }
        )
    }

    pendingDelete?.let { targets ->
        val label = if (targets.size == 1) targets.first().name else "${targets.size} package(s)"
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.python_deps_delete_confirm_title)) },
            text = { Text(stringResource(R.string.python_deps_delete_confirm_body, label)) },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    pendingDelete = null
                    scope.launch {
                        val removed = withContext(Dispatchers.IO) { app.pythonHost.deletePackages(targets) }
                        status = deletedTemplate.format(removed)
                        refreshDeps()
                    }
                }) {
                    Text(stringResource(R.string.delete_confirm_button), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.backup_import_cancel))
                }
            }
        )
    }
}
