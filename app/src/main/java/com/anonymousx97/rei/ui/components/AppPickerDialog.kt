package com.anonymousx97.rei.ui.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import java.util.Locale

internal data class AppEntry(
    val packageName: String,
    val label: String,
    val available: Boolean
)

/**
 * Shared searchable multi-select app picker with Select All / Deselect All.
 *
 * When [confirmSelectAllThreshold] is exceeded by a Select All action, prompts for
 * explicit confirmation before adding sensitive/unreviewed apps.
 */
@Composable
internal fun AppPickerDialog(
    title: String,
    apps: List<AppEntry>,
    loading: Boolean,
    selectedPackages: Set<String>,
    unavailableLabel: String,
    emptyMessage: String = stringResource(R.string.allowlist_empty_results),
    confirmSelectAllThreshold: Int = Int.MAX_VALUE,
    onToggle: (packageName: String, selected: Boolean) -> Unit,
    onSetSelected: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val rhythm = LocalSlateRhythm.current
    var searchQuery by remember { mutableStateOf("") }
    var pendingSelectAll by remember { mutableStateOf<Set<String>?>(null) }

    val filteredApps = remember(apps, searchQuery) {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            apps
        } else {
            apps.filter {
                it.label.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
        }
    }

    val visiblePackages = remember(filteredApps) {
        filteredApps.map { it.packageName }.toSet()
    }
    val visibleSelectedCount = remember(visiblePackages, selectedPackages) {
        visiblePackages.count { it in selectedPackages }
    }
    val allVisibleSelected = visiblePackages.isNotEmpty() && visibleSelectedCount == visiblePackages.size
    val hasHiddenSelections = (selectedPackages - visiblePackages).isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                SlateSearchField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholderText = stringResource(R.string.allowlist_search_hint),
                    clearContentDescription = stringResource(R.string.commands_search_close),
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
                if (!loading && visiblePackages.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(
                                R.string.allowlist_selected_count,
                                visibleSelectedCount,
                                visiblePackages.size
                            ),
                            fontSize = rhythm.captionSize,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        TextButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (allVisibleSelected) {
                                    onSetSelected(selectedPackages - visiblePackages)
                                } else {
                                    val toAdd = visiblePackages - selectedPackages
                                    if (toAdd.size > confirmSelectAllThreshold) {
                                        pendingSelectAll = toAdd
                                    } else {
                                        onSetSelected(selectedPackages + visiblePackages)
                                    }
                                }
                            }
                        ) {
                            Text(
                                text = if (allVisibleSelected) {
                                    stringResource(R.string.allowlist_deselect_all)
                                } else {
                                    stringResource(R.string.allowlist_select_all)
                                }
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.height(rhythm.formGap))
                }
                when {
                    loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        }
                    }
                    filteredApps.isEmpty() -> {
                        Text(
                            text = if (apps.isEmpty()) emptyMessage else stringResource(R.string.allowlist_empty_results),
                            fontSize = rhythm.bodySize,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp)
                        ) {
                            items(filteredApps, key = { it.packageName }) { entry ->
                                val checked = entry.packageName in selectedPackages
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onToggle(entry.packageName, !checked)
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { next ->
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onToggle(entry.packageName, next)
                                        }
                                    )
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(start = 8.dp)
                                    ) {
                                        Text(
                                            text = entry.label,
                                            fontSize = rhythm.emphasisSize,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (entry.available) {
                                                entry.packageName
                                            } else {
                                                "${entry.packageName} · $unavailableLabel"
                                            },
                                            fontSize = rhythm.captionSize,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.allowlist_done))
            }
        },
        dismissButton = {
            if (selectedPackages.isNotEmpty() && (!allVisibleSelected || hasHiddenSelections)) {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSetSelected(emptySet())
                }) {
                    Text(
                        stringResource(R.string.allowlist_clear_all),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    )

    pendingSelectAll?.let { toAdd ->
        AlertDialog(
            onDismissRequest = { pendingSelectAll = null },
            title = { Text(stringResource(R.string.allowlist_select_all_confirm_title)) },
            text = {
                Text(stringResource(R.string.allowlist_select_all_confirm_message, toAdd.size))
            },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    pendingSelectAll = null
                    onSetSelected(selectedPackages + toAdd)
                }) {
                    Text(stringResource(R.string.allowlist_select_all))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSelectAll = null }) {
                    Text(stringResource(R.string.commands_cancel))
                }
            }
        )
    }
}

/**
 * Loads launchable apps off the main thread, excluding this app.
 *
 * When [allowedPool] is null, includes all launchable apps (global allowlist picker).
 * When [allowedPool] is non-null, includes only packages in [allowedPool] (per-built-in picker).
 * Already-[selectedPackages] missing from the pool remain listed with `available = false` so the
 * user can see and remove them.
 */
internal fun loadAppEntries(
    context: Context,
    selectedPackages: Set<String>,
    allowedPool: Set<String>? = null
): List<AppEntry> {
    val pm = context.packageManager
    val ownPkg = context.packageName
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
    } catch (_: Exception) {
        emptyList()
    }
    val labelsByPkg = LinkedHashMap<String, String>()
    for (info in resolved) {
        val pkg = info.activityInfo?.packageName ?: continue
        if (pkg.isBlank() || pkg == ownPkg || labelsByPkg.containsKey(pkg)) continue
        labelsByPkg[pkg] = try {
            info.loadLabel(pm).toString().ifBlank { pkg }
        } catch (_: Exception) {
            pkg
        }
    }

    val byPackage = LinkedHashMap<String, AppEntry>()
    val pool = allowedPool ?: labelsByPkg.keys
    for (pkg in pool) {
        if (pkg.isBlank() || pkg == ownPkg || byPackage.containsKey(pkg)) continue
        val label = labelsByPkg[pkg] ?: try {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(appInfo).toString().ifBlank { pkg }
        } catch (_: Exception) {
            pkg
        }
        byPackage[pkg] = AppEntry(packageName = pkg, label = label, available = true)
    }
    for (pkg in selectedPackages) {
        if (pkg.isNotBlank() && pkg != ownPkg && !byPackage.containsKey(pkg)) {
            byPackage[pkg] = AppEntry(packageName = pkg, label = labelsByPkg[pkg] ?: pkg, available = false)
        }
    }
    return byPackage.values.sortedWith(
        compareByDescending<AppEntry> { it.packageName in selectedPackages }
            .thenBy { it.label.lowercase(Locale.getDefault()) }
            .thenBy { it.packageName }
    )
}
