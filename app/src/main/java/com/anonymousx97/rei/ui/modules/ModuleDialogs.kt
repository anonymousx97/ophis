package com.anonymousx97.rei.ui.modules

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.anonymousx97.rei.R
import com.anonymousx97.rei.module.InstalledModule
import com.anonymousx97.rei.module.ModuleLimits
import com.anonymousx97.rei.module.ModuleRuntime
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateTextField

@Composable
internal fun NewAdapterDialog(
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    var pkgInput by remember { mutableStateOf("") }
    var pkgError by remember { mutableStateOf<String?>(null) }
    val invalidPkgMsg = stringResource(R.string.modules_adapters_pkg_invalid)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.modules_adapters_new_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                SlateTextField(
                    value = pkgInput,
                    onValueChange = {
                        pkgInput = it.trim().take(120)
                        pkgError = null
                    },
                    label = { Text(stringResource(R.string.modules_adapters_pkg_label)) },
                    placeholder = { Text(stringResource(R.string.modules_adapters_pkg_hint)) },
                    singleLine = true
                )
                pkgError?.let { msg ->
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Text(text = msg, fontSize = rhythm.bodySize, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (!ModuleLimits.isValidPackageName(pkgInput)) {
                    pkgError = invalidPkgMsg
                    return@TextButton
                }
                onCreate(pkgInput)
            }) {
                Text(stringResource(R.string.modules_adapters_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.commands_cancel))
            }
        }
    )
}

@Composable
internal fun ModuleTraceDialog(
    mod: InstalledModule,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    val err = mod.errorState
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.modules_trace_title, mod.effective.name)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(
                        R.string.modules_trace_meta,
                        err.reason ?: ModuleRuntime.REASON_RUNTIME_ERROR,
                        err.consecutiveErrors
                    ),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(modifier = Modifier.height(rhythm.formGap))
                Text(
                    text = err.lastTrace?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.modules_trace_unavailable),
                    fontSize = rhythm.captionSize,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.modules_trace_retry))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.modules_close))
            }
        }
    )
}

@Composable
internal fun ConfirmModuleActionDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.commands_cancel))
            }
        }
    )
}
