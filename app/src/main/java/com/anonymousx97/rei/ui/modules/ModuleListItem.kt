package com.anonymousx97.rei.ui.modules

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import com.anonymousx97.rei.manager.SecurityGuard
import com.anonymousx97.rei.module.ConflictSource
import com.anonymousx97.rei.module.InstalledModule
import com.anonymousx97.rei.module.ModuleConflict
import com.anonymousx97.rei.module.ModuleLimits
import com.anonymousx97.rei.module.ModuleRuntime
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.components.SlateItemCard

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModuleListItem(
    mod: InstalledModule,
    prefix: String,
    modConflicts: List<ModuleConflict>,
    securityGuard: SecurityGuard,
    onToggleEnabled: (Boolean) -> Unit,
    onOpenTrace: () -> Unit,
    onEdit: () -> Unit,
    onEditScript: () -> Unit,
    onOpenEnv: () -> Unit,
    onReload: () -> Unit,
    onInstallReqs: () -> Unit,
    onResetOrDelete: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    val eff = mod.effective
    val err = mod.errorState
    val isActive = eff.enabled && !err.autoPaused
    val builtinGlobal = mod.isBuiltin && securityGuard.isBuiltInGlobal(eff.id)
    val builtinFollow = !mod.isBuiltin || securityGuard.isBuiltInFollowAllowlist(eff.id)
    val builtinApps = if (mod.isBuiltin) securityGuard.getBuiltInApps(eff.id) else emptySet()

    SlateItemCard {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = eff.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = rhythm.emphasisSize,
                        color = MaterialTheme.colorScheme.primary.copy(
                            alpha = if (isActive) 1f else 0.55f
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = buildString {
                        append("v${eff.version} · ${eff.id}")
                        append(if (mod.isBuiltin) " · built-in" else " · plugin")
                        if (eff.author.isNotBlank()) append(" · ${eff.author}")
                    }
                    Text(
                        text = meta,
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = eff.enabled,
                    onCheckedChange = onToggleEnabled
                )
            }

            if (eff.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                Text(
                    text = eff.description,
                    fontSize = rhythm.bodySize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(rhythm.tightGap))
            val appsLabel = when {
                builtinGlobal -> stringResource(R.string.builtin_global_active)
                mod.isBuiltin && !builtinFollow && builtinApps.isNotEmpty() ->
                    stringResource(R.string.modules_apps_builtin_custom, builtinApps.size)
                mod.isBuiltin && !builtinFollow ->
                    stringResource(R.string.builtins_scope_custom_empty)
                eff.apps.isEmpty() ->
                    stringResource(R.string.modules_apps_all_allowlisted)
                else ->
                    stringResource(R.string.modules_apps_count, eff.apps.size)
            }
            Text(
                text = stringResource(R.string.modules_info_apps, appsLabel),
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = when {
                    eff.triggers.isEmpty() ->
                        stringResource(R.string.modules_info_prefix_global, prefix)
                    eff.triggers.size == 1 ->
                        stringResource(R.string.modules_info_prefix_single, eff.triggers.first())
                    else ->
                        stringResource(
                            R.string.modules_info_prefix_multi,
                            eff.triggers.joinToString("  ")
                        )
                },
                fontSize = rhythm.captionSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (eff.commands.isNotEmpty()) {
                Text(
                    text = stringResource(
                        R.string.modules_info_triggers,
                        eff.fullTriggers(prefix).joinToString(", ")
                    ),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (err.autoPaused || err.consecutiveErrors > 0) {
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.clickable(onClick = onOpenTrace)
                ) {
                    Text(
                        text = if (err.autoPaused) {
                            stringResource(
                                R.string.modules_badge_auto_paused,
                                err.reason ?: ModuleRuntime.REASON_LOAD_ERROR
                            )
                        } else {
                            stringResource(
                                R.string.modules_badge_errors,
                                err.consecutiveErrors,
                                ModuleLimits.MAX_AUTO_PAUSE_ERRORS
                            )
                        },
                        fontSize = rhythm.captionSize,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (modConflicts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(rhythm.tightGap))
                modConflicts.take(3).forEach { conflict ->
                    val otherLabel = when (conflict.source) {
                        ConflictSource.BUILT_IN -> stringResource(R.string.modules_conflict_builtin)
                        ConflictSource.CUSTOM_COMMAND -> stringResource(R.string.modules_conflict_custom)
                        ConflictSource.MODULE -> conflict.otherId ?: stringResource(R.string.modules_conflict_module)
                    }
                    Text(
                        text = stringResource(
                            R.string.modules_conflict_line,
                            conflict.trigger,
                            conflict.conflictsWith,
                            otherLabel
                        ),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (modConflicts.size > 3) {
                    Text(
                        text = stringResource(
                            R.string.modules_conflict_more,
                            modConflicts.size - 3
                        ),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            Spacer(modifier = Modifier.height(rhythm.tightGap))
            SlateDivider()
            Spacer(modifier = Modifier.height(rhythm.tightGap))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                ActionLink(stringResource(R.string.modules_action_edit), MaterialTheme.colorScheme.primary, onEdit)
                ActionLink(stringResource(R.string.modules_action_script), MaterialTheme.colorScheme.primary, onEditScript)
                if (!mod.isBuiltin) {
                    ActionLink(
                        if (eff.env.isNotEmpty()) "Env (${eff.env.size})" else "Env",
                        MaterialTheme.colorScheme.primary,
                        onOpenEnv
                    )
                }
                ActionLink(stringResource(R.string.modules_action_reload), MaterialTheme.colorScheme.onSurfaceVariant, onReload)
                if (eff.reqs.isNotEmpty()) {
                    ActionLink(
                        stringResource(R.string.modules_action_install_reqs),
                        MaterialTheme.colorScheme.primary,
                        onInstallReqs
                    )
                }
                ActionLink(
                    stringResource(if (mod.isBuiltin) R.string.modules_action_reset else R.string.modules_action_delete),
                    MaterialTheme.colorScheme.error,
                    onResetOrDelete
                )
                if (mod.override != null && !mod.override.isEmpty()) {
                    Text(
                        text = stringResource(R.string.modules_overridden_badge),
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionLink(
    label: String,
    color: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    Text(
        text = label,
        fontSize = rhythm.bodySize,
        fontWeight = FontWeight.Medium,
        color = color,
        modifier = Modifier.clickable(
            interactionSource = null,
            indication = null,
            onClick = onClick
        )
    )
}
