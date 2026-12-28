package com.anonymousx97.ophis.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.manager.DumpBuffer
import com.anonymousx97.ophis.manager.RamPolicy
import com.anonymousx97.ophis.manager.SecurityGuard
import com.anonymousx97.ophis.manager.StatsManager
import com.anonymousx97.ophis.module.ModuleRuntime
import com.anonymousx97.ophis.service.requestPauseTileUpdate
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm
import com.anonymousx97.ophis.ui.components.ScreenTitle
import com.anonymousx97.ophis.ui.components.SlateCard
import com.anonymousx97.ophis.ui.components.SlateDivider
import com.anonymousx97.ophis.ui.components.StatusPillChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

private fun checkServiceEnabled(context: Context): Boolean {
    val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_GENERIC)
    return enabledServices.any {
        it.resolveInfo.serviceInfo.packageName == context.packageName
    }
}

/**
 * Best-effort read of the framework's hidden `crashed` flag: a service stuck in the "crashed
 * services" limbo still reports as enabled, so [checkServiceEnabled] cannot see it. Returns
 * false whenever the reflection is unavailable — everything here is guarded (#125). Deliberate
 * hidden-API reflection: on API 36+ the read throws, the catch returns false, and the banner
 * simply falls back to the crash-marker pref.
 */
@SuppressLint("SoonBlockedPrivateApi")
private fun isServiceCrashed(context: Context): Boolean {
    return try {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val field = AccessibilityServiceInfo::class.java.getDeclaredField("crashed")
        am.getInstalledAccessibilityServiceList().any {
            try {
                it.resolveInfo.serviceInfo.packageName == context.packageName && field.getBoolean(it)
            } catch (_: Exception) {
                false
            }
        }
    } catch (_: Exception) {
        false
    }
}

/** Timestamp of the last uncaught crash recorded by [OphisApp], or 0. */
private fun readCrashMarker(context: Context): Long =
    try {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getLong(OphisApp.PREF_SERVICE_DIED_AT, 0L)
    } catch (_: Exception) {
        0L
    }

private fun clearCrashMarker(context: Context) {
    try {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().remove(OphisApp.PREF_SERVICE_DIED_AT).apply()
    } catch (_: Exception) {
    }
}

private data class DashboardSnapshot(
    val enabled: Boolean,
    val killed: Boolean,
    val plugins: Int,
    val tasks: Int,
    val jobs: Int,
    val dumps: Int,
    val ramLabel: String,
    val monthly: Int,
    val favorite: String?,
    val daily: List<Pair<String, Int>>
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DashboardScreen(
    commandManager: CommandManager,
    statsManager: StatsManager,
    securityGuard: SecurityGuard,
    app: OphisApp? = null,
    moduleRuntime: ModuleRuntime? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var isServiceEnabled by remember { mutableStateOf(checkServiceEnabled(context)) }
    var isPaused by remember { mutableStateOf(securityGuard.isPaused()) }
    var isRuntimeReady by remember { mutableStateOf(app?.isRuntimeReady ?: false) }
    var allowedAppsCount by remember { mutableIntStateOf(securityGuard.getAllowedApps().size) }
    var pluginsCount by remember { mutableIntStateOf(moduleRuntime?.peekModules()?.count { !it.isBuiltin } ?: 0) }
    var tasksCount by remember { mutableIntStateOf(app?.taskScheduler?.taskMetaList?.size ?: 0) }
    var jobsCount by remember { mutableIntStateOf(0) }
    var dumpsCount by remember { mutableIntStateOf(0) }
    var ramMb by remember { mutableStateOf("0.0 MB") }
    // Set when the process died unexpectedly (crash marker) or the framework holds the service
    // in the crashed limbo (hidden flag) — the enabled-state check cannot see either.
    var showKilledBanner by remember { mutableStateOf(false) }

    // Stats state
    var monthlyRequests by remember { mutableIntStateOf(statsManager.monthlyRequests) }
    var favoriteCommand by remember { mutableStateOf(statsManager.favoriteCommand) }
    var dailyCounts by remember { mutableStateOf(statsManager.dailyCounts()) }

    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(context) {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val listener = AccessibilityManager.AccessibilityStateChangeListener {
            isServiceEnabled = checkServiceEnabled(context)
        }
        am.addAccessibilityStateChangeListener(listener)
        onDispose { am.removeAccessibilityStateChangeListener(listener) }
    }

    DisposableEffect(securityGuard) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == SecurityGuard.PREF_GLOBAL_PAUSED || key == SecurityGuard.PREF_ALLOWED_APPS) {
                isPaused = securityGuard.isPaused()
                allowedAppsCount = securityGuard.getAllowedApps().size
            }
        }
        securityGuard.registerListener(listener)
        onDispose { securityGuard.unregisterListener(listener) }
    }

    LaunchedEffect(app, isServiceEnabled, isRuntimeReady) {
        if (app != null && isServiceEnabled && !isRuntimeReady) {
            while (!app.isRuntimeReady) {
                kotlinx.coroutines.delay(250L)
            }
            isRuntimeReady = true
            pluginsCount = moduleRuntime?.peekModules()?.count { !it.isBuiltin } ?: pluginsCount
            tasksCount = app.taskScheduler.taskMetaList.size
            jobsCount = withContext(Dispatchers.IO) { app.taskStore.list().size }
        }
    }

    LaunchedEffect(lifecycleOwner) {
        val lifecycle = lifecycleOwner.lifecycle
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val snap = withContext(Dispatchers.IO) {
                DashboardSnapshot(
                    enabled = checkServiceEnabled(context),
                    killed = readCrashMarker(context) > 0L || isServiceCrashed(context),
                    plugins = moduleRuntime?.peekModules()?.count { !it.isBuiltin } ?: 0,
                    tasks = app?.taskScheduler?.taskMetaList?.size ?: 0,
                    jobs = app?.taskStore?.list()?.size ?: 0,
                    dumps = DumpBuffer.listRecords().size,
                    ramLabel = app?.let {
                        String.format(Locale.US, "%.1f MB", it.currentManagedRamBytes() / RamPolicy.BYTES_PER_MB.toDouble())
                    } ?: "0.0 MB",
                    monthly = statsManager.monthlyRequests,
                    favorite = statsManager.favoriteCommand,
                    daily = statsManager.dailyCounts()
                )
            }
            isServiceEnabled = snap.enabled
            isRuntimeReady = app?.isRuntimeReady ?: false
            allowedAppsCount = securityGuard.getAllowedApps().size
            pluginsCount = snap.plugins
            tasksCount = snap.tasks
            jobsCount = snap.jobs
            dumpsCount = snap.dumps
            ramMb = snap.ramLabel
            monthlyRequests = snap.monthly
            favoriteCommand = snap.favorite
            dailyCounts = snap.daily
            showKilledBanner = snap.killed
        }
    }

    val noData = stringResource(R.string.dashboard_no_data)
    val rhythm = LocalSlateRhythm.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { }
            .padding(horizontal = rhythm.screenPaddingH, vertical = rhythm.screenPaddingV)
    ) {
        ScreenTitle(stringResource(R.string.dashboard_title))

        // Service status chip (tap to toggle Global Pause) + Magisk-style live info chips
        SlateCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPillChip(
                    label = when {
                        !isServiceEnabled -> stringResource(R.string.service_status_inactive)
                        isPaused -> stringResource(R.string.service_status_paused)
                        app != null && !isRuntimeReady -> "Starting…"
                        else -> stringResource(R.string.service_status_active)
                    },
                    active = isServiceEnabled && !isPaused && (app == null || isRuntimeReady),
                    isError = !isServiceEnabled,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (!isServiceEnabled) {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        } else {
                            val nextPaused = !isPaused
                            isPaused = nextPaused
                            securityGuard.setPaused(nextPaused)
                            requestPauseTileUpdate(context)
                        }
                    }
                )
                if (!isServiceEnabled) {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.heightIn(min = 42.dp)
                    ) {
                        Text(stringResource(R.string.service_enable))
                    }
                }
            }

            Spacer(modifier = Modifier.height(rhythm.groupGap))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                InfoChip("Plugins", "$pluginsCount")
                InfoChip("Tasks", "$tasksCount")
                InfoChip("Triggers", "$jobsCount")
                InfoChip("Apps", "$allowedAppsCount")
                InfoChip("RAM", ramMb)
                InfoChip("Dumps", "$dumpsCount")
            }
        }

        Spacer(modifier = Modifier.height(rhythm.cardGap))

        // Interrupted-service banner: the toggle can still read "on" while the process is dead.
        if (showKilledBanner) {
            SlateCard {
                Text(
                    text = stringResource(R.string.dashboard_service_killed_title),
                    fontSize = rhythm.emphasisSize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                Text(
                    text = stringResource(R.string.dashboard_service_killed_message),
                    fontSize = rhythm.bodySize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(rhythm.groupGap))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(rhythm.groupGap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            clearCrashMarker(context)
                            showKilledBanner = false
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.service_enable))
                    }
                    TextButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            clearCrashMarker(context)
                            showKilledBanner = false
                        }
                    ) {
                        Text(stringResource(R.string.dashboard_service_killed_dismiss))
                    }
                }
            }
            Spacer(modifier = Modifier.height(rhythm.cardGap))
        }

        // Usage statistics card
        SlateCard(modifier = Modifier.weight(1f)) {
            // Summary row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = "$monthlyRequests",
                        fontSize = rhythm.statSize,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.dashboard_monthly_requests),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(
                    modifier = Modifier.weight(1f, fill = false).padding(start = 12.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = favoriteCommand ?: noData,
                        fontSize = rhythm.statSize,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.dashboard_favorite_command),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(rhythm.groupGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.groupGap))

            // 7-day bar chart
            Text(
                text = stringResource(R.string.dashboard_last_7_days),
                fontSize = rhythm.bodySize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(rhythm.formGap))

            val maxCount = dailyCounts.maxOfOrNull { it.second } ?: 0
            val dayNameFmt = remember { SimpleDateFormat("EEE", Locale.getDefault()) }
            val dateParseFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                dailyCounts.forEach { (dateStr, count) ->
                    val dayLabel = try {
                        val date = dateParseFmt.parse(dateStr)
                        dayNameFmt.format(date!!).take(3)
                    } catch (_: Exception) { "?" }

                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (count > 0) "$count" else "",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(rhythm.tightGap))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(if (maxCount > 0) (count.toFloat() / maxCount).coerceAtLeast(if (count > 0) 0.05f else 0f) else 0f)
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                        Spacer(modifier = Modifier.height(rhythm.tightGap))
                        Text(
                            text = dayLabel,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoChip(label: String, value: String) {
    val rhythm = LocalSlateRhythm.current
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = label,
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                fontSize = rhythm.captionSize,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
