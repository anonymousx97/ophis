package com.anonymousx97.rei.ui

import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.anonymousx97.rei.R
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.CommandManager
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.module.InstalledModule
import com.anonymousx97.rei.module.ModuleConflict
import com.anonymousx97.rei.module.ModuleInstallResult
import com.anonymousx97.rei.module.ModuleOverridesStore
import com.anonymousx97.rei.module.ModuleRuntime
import com.anonymousx97.rei.module.StoredAdapterRecord
import com.anonymousx97.rei.module.StoredModuleRecord
import com.anonymousx97.rei.module.buildAdapterTemplate
import com.anonymousx97.rei.module.buildModuleTemplate
import com.anonymousx97.rei.module.detectModuleConflicts
import com.anonymousx97.rei.ui.components.AppEntry
import com.anonymousx97.rei.ui.components.AppPickerDialog
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.ScreenTitle
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.components.SlateSearchField
import com.anonymousx97.rei.ui.components.StatusPillChip
import com.anonymousx97.rei.ui.components.loadAppEntries
import com.anonymousx97.rei.ui.modules.AdapterListItem
import com.anonymousx97.rei.ui.modules.ConfirmModuleActionDialog
import com.anonymousx97.rei.ui.modules.LuaScriptEditorDialog
import com.anonymousx97.rei.ui.modules.ModuleEnvDialog
import com.anonymousx97.rei.ui.modules.ModuleListItem
import com.anonymousx97.rei.ui.modules.ModuleOverrideDialog
import com.anonymousx97.rei.ui.modules.ModuleTraceDialog
import com.anonymousx97.rei.ui.modules.NewAdapterDialog
import com.anonymousx97.rei.ui.modules.ScriptEditorState
import com.anonymousx97.rei.ui.modules.queryDisplayName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModulesScreen(
    commandManager: CommandManager,
    securityGuard: SecurityGuard,
    moduleRuntime: ModuleRuntime
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val rhythm = LocalSlateRhythm.current

    var prefix by remember { mutableStateOf(commandManager.getTriggerPrefix()) }
    var modules by remember { mutableStateOf<List<InstalledModule>>(emptyList()) }
    var conflictsByModule by remember { mutableStateOf<Map<String, List<ModuleConflict>>>(emptyMap()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(securityGuard.isPaused()) }
    var commandsPaused by remember { mutableStateOf(securityGuard.isCommandsPaused()) }
    var allowedApps by remember { mutableStateOf(securityGuard.getAllowedApps()) }
    var showAllowlistDialog by remember { mutableStateOf(false) }
    var pickerApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var pickerLoading by remember { mutableStateOf(false) }

    LaunchedEffect(showAllowlistDialog) {
        if (showAllowlistDialog) {
            pickerLoading = true
            val current = securityGuard.getAllowedApps()
            allowedApps = current
            pickerApps = withContext(Dispatchers.IO) {
                loadAppEntries(context, current, allowedPool = null)
            }
            pickerLoading = false
        }
    }

    var editingModule by remember { mutableStateOf<InstalledModule?>(null) }
    var envModule by remember { mutableStateOf<InstalledModule?>(null) }
    var scriptEditorState by remember { mutableStateOf<ScriptEditorState?>(null) }
    var traceModule by remember { mutableStateOf<InstalledModule?>(null) }
    var deleteModule by remember { mutableStateOf<InstalledModule?>(null) }
    var resetModule by remember { mutableStateOf<InstalledModule?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showAdapters by rememberSaveable { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var adapters by remember { mutableStateOf<List<StoredAdapterRecord>>(emptyList()) }
    var showNewAdapterDialog by remember { mutableStateOf(false) }
    var resetAdapter by remember { mutableStateOf<StoredAdapterRecord?>(null) }
    var deleteAdapter by remember { mutableStateOf<StoredAdapterRecord?>(null) }

    LaunchedEffect(showAdapters) {
        if (!showAdapters && selectedTab == 2) selectedTab = 0
    }
    val safeSelectedTab = if (showAdapters) selectedTab.coerceIn(0, 2) else selectedTab.coerceIn(0, 1)

    val userModules = remember(modules) { modules.filter { !it.isBuiltin } }
    val builtinModules = remember(modules) { modules.filter { it.isBuiltin } }
    val activeTabModules = if (safeSelectedTab == 0) userModules else builtinModules

    val filteredAdapters = remember(adapters, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) adapters else adapters.filter { it.packageName.contains(q, ignoreCase = true) }
    }
    val filteredModules = remember(activeTabModules, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) activeTabModules
        else activeTabModules.filter { mod ->
            val eff = mod.effective
            eff.name.contains(q, ignoreCase = true) ||
                eff.id.contains(q, ignoreCase = true) ||
                eff.description.contains(q, ignoreCase = true) ||
                eff.commands.any { it.contains(q, ignoreCase = true) }
        }
    }

    val importOkTemplate = stringResource(R.string.modules_import_success)
    val importPausedHint = stringResource(R.string.modules_import_paused_hint)
    val importErrTemplate = stringResource(R.string.modules_import_error)
    val readScriptErrMsg = stringResource(R.string.modules_editor_read_error)
    val sdkResetDoneMsg = stringResource(R.string.modules_sdk_reset_done)
    val deletedMsg = stringResource(R.string.modules_deleted)
    val resetMsg = stringResource(R.string.modules_builtin_reset_done)
    val adapterSavedTemplate = stringResource(R.string.modules_adapters_saved)
    val adapterResetMsg = stringResource(R.string.modules_adapters_reset_done)
    val adapterDeletedMsg = stringResource(R.string.modules_adapters_deleted)
    val adapterReadErrMsg = stringResource(R.string.modules_adapters_read_error)

    suspend fun refreshList() {
        val currentPrefix = commandManager.getTriggerPrefix()
        val paused = securityGuard.isPaused()
        val (list, conflictMap, adapterList) = withContext(Dispatchers.IO) {
            val installed = moduleRuntime.refreshCache(currentPrefix)
            val conflicts = detectModuleConflicts(
                modules = installed.map { it.effective },
                builtInTriggers = emptySet(),
                customTriggers = emptySet(),
                globalPrefix = currentPrefix
            )
            Triple(installed, conflicts.groupBy { it.moduleId }, moduleRuntime.store.listAdapters())
        }
        prefix = currentPrefix
        isPaused = paused
        modules = list
        conflictsByModule = conflictMap
        adapters = adapterList
    }

    LaunchedEffect(Unit) { refreshList() }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { refreshList() }
    }

    DisposableEffect(moduleRuntime, securityGuard) {
        val runtimeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ModuleOverridesStore.PREF_REVISION) {
                scope.launch { refreshList() }
            }
        }
        val securityListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == SecurityGuard.PREF_GLOBAL_PAUSED ||
                key == SecurityGuard.PREF_COMMANDS_PAUSED ||
                securityGuard.isBuiltInPolicyKey(key)
            ) {
                commandsPaused = securityGuard.isCommandsPaused()
                isPaused = securityGuard.isPaused()
                if (key != SecurityGuard.PREF_COMMANDS_PAUSED) {
                    scope.launch { refreshList() }
                }
            }
        }
        moduleRuntime.overrides.registerRuntimeListener(runtimeListener)
        securityGuard.registerListener(securityListener)
        onDispose {
            moduleRuntime.overrides.unregisterRuntimeListener(runtimeListener)
            securityGuard.unregisterListener(securityListener)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            statusMessage = null
            try {
                val fileName = withContext(Dispatchers.IO) { queryDisplayName(context, uri) }
                val result = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext ModuleInstallResult.Error("Could not open selected file")
                    stream.use { moduleRuntime.store.installFromStream(it, fileName) }
                }
                when (result) {
                    is ModuleInstallResult.Error -> {
                        statusMessage = importErrTemplate.format(result.message)
                        statusIsError = true
                    }
                    is ModuleInstallResult.Success -> {
                        withContext(Dispatchers.IO) {
                            moduleRuntime.onModuleInstalled(result.config.id, prefix)
                        }
                        statusMessage = if (securityGuard.isPaused()) {
                            "${importOkTemplate.format(result.config.name)} · $importPausedHint"
                        } else {
                            importOkTemplate.format(result.config.name)
                        }
                        statusIsError = false
                    }
                }
                refreshList()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusMessage = importErrTemplate.format(e.message ?: "I/O error")
                statusIsError = true
            } finally {
                busy = false
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { }
                .padding(horizontal = rhythm.screenPaddingH, vertical = rhythm.screenPaddingV)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ScreenTitle(
                    stringResource(R.string.modules_title),
                    modifier = Modifier.weight(1f),
                    bottomPadding = 0.dp
                )
                IconButton(
                    enabled = !busy,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val targetScope = when (selectedTab) {
                            1 -> "builtins"
                            2 -> "adapters"
                            else -> "plugins"
                        }
                        scope.launch {
                            busy = true
                            statusMessage = null
                            try {
                                val ok = withContext(Dispatchers.IO) {
                                    moduleRuntime.reloadScope(targetScope, prefix)
                                }
                                refreshList()
                                statusMessage = if (ok) "Reloaded $targetScope" else "Python worker unavailable — reload skipped"
                                statusIsError = !ok
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                statusMessage = "Reload failed: ${e.message ?: e.javaClass.simpleName}"
                                statusIsError = true
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Reload active tab")
                    }
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.modules_menu_more)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.modules_import)) },
                            onClick = {
                                menuExpanded = false
                                importLauncher.launch(arrayOf("*/*"))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.modules_menu_show_adapters)) },
                            trailingIcon = { Checkbox(checked = showAdapters, onCheckedChange = null) },
                            onClick = {
                                val next = !showAdapters
                                if (!next && selectedTab == 2) selectedTab = 0
                                showAdapters = next
                                menuExpanded = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.modules_menu_reset_sdk)) },
                            onClick = {
                                menuExpanded = false
                                scope.launch {
                                    busy = true
                                    statusMessage = null
                                    try {
                                        val ok = withContext(Dispatchers.IO) { moduleRuntime.resetSdk(prefix) }
                                        refreshList()
                                        statusMessage = if (ok) sdkResetDoneMsg else null
                                        statusIsError = !ok
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(rhythm.tightGap))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                StatusPillChip(
                    label = stringResource(if (commandsPaused) R.string.tasks_paused_label else R.string.tasks_active_label),
                    active = !commandsPaused,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val next = !commandsPaused
                        commandsPaused = next
                        securityGuard.setCommandsPaused(next)
                    }
                )
                FilterChip(
                    selected = false,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        showAllowlistDialog = true
                    },
                    label = { Text("Apps (${allowedApps.size})", fontSize = rhythm.captionSize, maxLines = 1) }
                )
            }

            Spacer(modifier = Modifier.height(rhythm.titleGap))

            if (isPaused) {
                Text(
                    text = stringResource(R.string.modules_global_paused_note),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
            }
            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    fontSize = rhythm.captionSize,
                    color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                )
                Spacer(modifier = Modifier.height(rhythm.tightGap))
            }

            Spacer(modifier = Modifier.height(rhythm.tightGap))

            PrimaryTabRow(
                selectedTabIndex = safeSelectedTab,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                divider = { SlateDivider() }
            ) {
                Tab(
                    selected = safeSelectedTab == 0,
                    onClick = { selectedTab = 0 },
                    selectedContentColor = MaterialTheme.colorScheme.onSurface,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    text = { Text(stringResource(R.string.modules_tab_user, userModules.size), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
                Tab(
                    selected = safeSelectedTab == 1,
                    onClick = { selectedTab = 1 },
                    selectedContentColor = MaterialTheme.colorScheme.onSurface,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    text = { Text(stringResource(R.string.modules_tab_builtins, builtinModules.size), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
                if (showAdapters) {
                    Tab(
                        selected = safeSelectedTab == 2,
                        onClick = { selectedTab = 2 },
                        selectedContentColor = MaterialTheme.colorScheme.onSurface,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        text = { Text(stringResource(R.string.modules_tab_adapters, adapters.size), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(rhythm.cardGap))

            if ((safeSelectedTab == 2 && adapters.isNotEmpty()) || (safeSelectedTab != 2 && activeTabModules.isNotEmpty())) {
                SlateSearchField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholderText = stringResource(R.string.modules_search_hint),
                    clearContentDescription = stringResource(R.string.commands_search_close),
                    modifier = Modifier.padding(bottom = rhythm.cardGap)
                )
            }

            SlateCard(modifier = Modifier.weight(1f)) {
                if (safeSelectedTab == 2) {
                    if (adapters.isEmpty()) {
                        Text(
                            text = stringResource(R.string.modules_adapters_empty),
                            fontSize = rhythm.bodySize,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                            verticalArrangement = Arrangement.spacedBy(rhythm.listGap),
                            contentPadding = PaddingValues(bottom = 4.dp)
                        ) {
                            if (filteredAdapters.isEmpty() && searchQuery.isNotBlank()) {
                                item {
                                    Text(
                                        text = stringResource(R.string.modules_search_empty),
                                        fontSize = rhythm.bodySize,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            items(filteredAdapters, key = { it.packageName }) { adapter ->
                                AdapterListItem(
                                    adapter = adapter,
                                    onEditScript = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        scope.launch {
                                            val src = withContext(Dispatchers.IO) {
                                                moduleRuntime.store.readAdapterSource(adapter.packageName)
                                            }
                                            if (src != null) {
                                                scriptEditorState = ScriptEditorState(
                                                    titleName = adapter.packageName,
                                                    initialSource = src,
                                                    adapterPackage = adapter.packageName
                                                )
                                            } else {
                                                statusMessage = adapterReadErrMsg
                                                statusIsError = true
                                            }
                                        }
                                    },
                                    onResetOrDelete = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (adapter.isBundled) resetAdapter = adapter else deleteAdapter = adapter
                                    }
                                )
                            }
                        }
                    }
                } else if (activeTabModules.isEmpty()) {
                    Text(
                        text = stringResource(if (selectedTab == 0) R.string.modules_empty else R.string.modules_builtins_empty),
                        fontSize = rhythm.bodySize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                        verticalArrangement = Arrangement.spacedBy(rhythm.listGap),
                        contentPadding = PaddingValues(bottom = 4.dp)
                    ) {
                        if (filteredModules.isEmpty() && searchQuery.isNotBlank()) {
                            item {
                                Text(
                                    text = stringResource(R.string.modules_search_empty),
                                    fontSize = rhythm.bodySize,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        items(filteredModules, key = { it.effective.id }) { mod ->
                            val eff = mod.effective
                            ModuleListItem(
                                mod = mod,
                                prefix = prefix,
                                modConflicts = conflictsByModule[eff.id].orEmpty(),
                                securityGuard = securityGuard,
                                onToggleEnabled = { next ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scope.launch {
                                        withContext(Dispatchers.IO) { moduleRuntime.setModuleEnabled(eff.id, next, prefix) }
                                        refreshList()
                                    }
                                },
                                onOpenTrace = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    traceModule = mod
                                },
                                onEdit = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    editingModule = mod
                                },
                                onEditScript = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scope.launch {
                                        val src = withContext(Dispatchers.IO) {
                                            moduleRuntime.store.readEntrySource(
                                                StoredModuleRecord(mod.header, mod.file, isBuiltin = mod.isBuiltin)
                                            )
                                        }
                                        if (src != null) {
                                            scriptEditorState = ScriptEditorState(
                                                titleName = eff.name,
                                                initialSource = src,
                                                builtinId = if (mod.isBuiltin) eff.id else null
                                            )
                                        } else {
                                            statusMessage = readScriptErrMsg
                                            statusIsError = true
                                        }
                                    }
                                },
                                onOpenEnv = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    envModule = mod
                                },
                                onReload = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scope.launch {
                                        withContext(Dispatchers.IO) { moduleRuntime.reloadModule(eff.id, prefix) }
                                        refreshList()
                                    }
                                },
                                onInstallReqs = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scope.launch {
                                        val (ok, msg) = withContext(Dispatchers.IO) { moduleRuntime.installReqs(eff.reqs) }
                                        statusMessage = msg
                                        statusIsError = !ok
                                        refreshList()
                                    }
                                },
                                onResetOrDelete = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (mod.isBuiltin) resetModule = mod else deleteModule = mod
                                }
                            )
                        }
                    }
                }
            }
        }
        if (safeSelectedTab == 0 || safeSelectedTab == 2) {
            FloatingActionButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    statusMessage = null
                    if (safeSelectedTab == 2) {
                        showNewAdapterDialog = true
                    } else {
                        scriptEditorState = ScriptEditorState(titleName = null, initialSource = buildModuleTemplate(prefix))
                    }
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = stringResource(if (safeSelectedTab == 2) R.string.modules_adapters_new else R.string.modules_new_script)
                )
            }
        }
    }

    scriptEditorState?.let { editor ->
        LuaScriptEditorDialog(
            state = editor,
            moduleRuntime = moduleRuntime,
            globalPrefix = prefix,
            onSaved = { installedName ->
                scriptEditorState = null
                statusMessage = when {
                    editor.adapterPackage != null -> adapterSavedTemplate.format(installedName)
                    securityGuard.isPaused() -> "${importOkTemplate.format(installedName)} · $importPausedHint"
                    else -> importOkTemplate.format(installedName)
                }
                statusIsError = false
                scope.launch { refreshList() }
            },
            onDismiss = { scriptEditorState = null }
        )
    }

    if (showNewAdapterDialog) {
        NewAdapterDialog(
            onCreate = { pkgInput ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showNewAdapterDialog = false
                scope.launch {
                    val existing = withContext(Dispatchers.IO) { moduleRuntime.store.readAdapterSource(pkgInput) }
                    scriptEditorState = ScriptEditorState(
                        titleName = pkgInput,
                        initialSource = existing ?: buildAdapterTemplate(pkgInput),
                        adapterPackage = pkgInput
                    )
                }
            },
            onDismiss = { showNewAdapterDialog = false }
        )
    }

    resetAdapter?.let { adapter ->
        ConfirmModuleActionDialog(
            title = stringResource(R.string.modules_adapters_reset_title, adapter.packageName),
            message = stringResource(R.string.modules_adapters_reset_msg),
            confirmLabel = stringResource(R.string.modules_action_reset),
            onConfirm = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                resetAdapter = null
                scope.launch {
                    withContext(Dispatchers.IO) { moduleRuntime.store.resetAdapter(adapter.packageName) }
                    statusMessage = adapterResetMsg
                    statusIsError = false
                    refreshList()
                }
            },
            onDismiss = { resetAdapter = null }
        )
    }

    deleteAdapter?.let { adapter ->
        ConfirmModuleActionDialog(
            title = stringResource(R.string.modules_adapters_delete_title, adapter.packageName),
            message = stringResource(R.string.delete_confirm_message),
            confirmLabel = stringResource(R.string.delete_confirm_button),
            onConfirm = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                deleteAdapter = null
                scope.launch {
                    withContext(Dispatchers.IO) { moduleRuntime.store.deleteAdapter(adapter.packageName) }
                    statusMessage = adapterDeletedMsg
                    statusIsError = false
                    refreshList()
                }
            },
            onDismiss = { deleteAdapter = null }
        )
    }

    editingModule?.let { mod ->
        ModuleOverrideDialog(
            module = mod,
            globalPrefix = prefix,
            securityGuard = securityGuard,
            onSave = { override, builtinPolicy ->
                editingModule = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        if (mod.isBuiltin && builtinPolicy != null) {
                            securityGuard.setBuiltInGlobal(mod.effective.id, builtinPolicy.global)
                            securityGuard.setBuiltInFollowAllowlist(mod.effective.id, builtinPolicy.followAllowlist)
                            securityGuard.setBuiltInApps(mod.effective.id, builtinPolicy.apps)
                        }
                        moduleRuntime.saveOverride(mod.effective.id, override, prefix)
                    }
                    refreshList()
                }
            },
            onReset = {
                editingModule = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        if (mod.isBuiltin) securityGuard.clearBuiltInPolicy(mod.effective.id)
                        moduleRuntime.saveOverride(mod.effective.id, null, prefix)
                    }
                    refreshList()
                }
            },
            onDismiss = { editingModule = null }
        )
    }

    traceModule?.let { mod ->
        ModuleTraceDialog(
            mod = mod,
            onRetry = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                traceModule = null
                scope.launch {
                    withContext(Dispatchers.IO) { moduleRuntime.clearErrorAndRetry(mod.effective.id, prefix) }
                    refreshList()
                }
            },
            onDismiss = { traceModule = null }
        )
    }

    envModule?.let { mod ->
        val app = context.applicationContext as ReiApp
        ModuleEnvDialog(
            title = mod.effective.name,
            moduleId = mod.effective.id,
            declaredKeys = mod.effective.env,
            envStore = app.moduleEnvStore,
            onDismiss = { envModule = null }
        )
    }

    resetModule?.let { mod ->
        ConfirmModuleActionDialog(
            title = stringResource(R.string.modules_builtin_reset_title, mod.effective.name),
            message = stringResource(R.string.modules_builtin_reset_msg),
            confirmLabel = stringResource(R.string.modules_action_reset),
            onConfirm = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                resetModule = null
                scope.launch {
                    withContext(Dispatchers.IO) { moduleRuntime.resetBuiltin(mod.effective.id, prefix) }
                    statusMessage = resetMsg
                    statusIsError = false
                    refreshList()
                }
            },
            onDismiss = { resetModule = null }
        )
    }

    deleteModule?.let { mod ->
        ConfirmModuleActionDialog(
            title = stringResource(R.string.modules_delete_title, mod.effective.name),
            message = stringResource(R.string.delete_confirm_message),
            confirmLabel = stringResource(R.string.delete_confirm_button),
            onConfirm = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                deleteModule = null
                scope.launch {
                    withContext(Dispatchers.IO) { moduleRuntime.deleteModule(mod.effective.id, prefix) }
                    statusMessage = deletedMsg
                    statusIsError = false
                    refreshList()
                }
            },
            onDismiss = { deleteModule = null }
        )
    }

    if (showAllowlistDialog) {
        AppPickerDialog(
            title = stringResource(R.string.allowlist_title),
            apps = pickerApps,
            loading = pickerLoading,
            selectedPackages = allowedApps,
            unavailableLabel = "Unavailable",
            onToggle = { pkg, selected ->
                securityGuard.setAppAllowed(pkg, selected)
                allowedApps = if (selected) allowedApps + pkg else allowedApps - pkg
            },
            onSetSelected = { updated ->
                securityGuard.setAllowedApps(updated)
                allowedApps = updated
            },
            onDismiss = { showAllowlistDialog = false }
        )
    }
}
