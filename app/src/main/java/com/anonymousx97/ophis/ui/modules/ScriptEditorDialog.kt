package com.anonymousx97.ophis.ui.modules

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.anonymousx97.ophis.R
import com.anonymousx97.ophis.module.ModuleInstallResult
import com.anonymousx97.ophis.module.ModuleRuntime
import com.anonymousx97.ophis.ui.components.LocalSlateRhythm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ScriptEditorState(
    val titleName: String?,
    val initialSource: String,
    val builtinId: String? = null,
    val adapterPackage: String? = null
)

@Composable
internal fun LuaScriptEditorDialog(
    state: ScriptEditorState,
    moduleRuntime: ModuleRuntime,
    globalPrefix: String,
    onSaved: (installedName: String) -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val rhythm = LocalSlateRhythm.current
    val scope = rememberCoroutineScope()
    var source by remember(state) { mutableStateOf(state.initialSource) }
    var saving by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = {
            Text(
                when {
                    state.adapterPackage != null ->
                        stringResource(R.string.modules_adapters_editor_title, state.adapterPackage)
                    state.titleName == null ->
                        stringResource(R.string.modules_editor_title_new)
                    else ->
                        stringResource(R.string.modules_editor_title_edit, state.titleName)
                }
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.modules_editor_hint),
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(rhythm.formGap))
                OutlinedTextField(
                    value = source,
                    onValueChange = {
                        source = it
                        errorMsg = null
                    },
                    textStyle = LocalTextStyle.current.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = rhythm.captionSize
                    ),
                    singleLine = false,
                    maxLines = Int.MAX_VALUE,
                    enabled = !saving,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 200.dp, max = 420.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                    )
                )
                errorMsg?.let { msg ->
                    Spacer(modifier = Modifier.height(rhythm.tightGap))
                    Text(
                        text = msg,
                        fontSize = rhythm.bodySize,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && source.isNotBlank(),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch {
                        saving = true
                        errorMsg = null
                        val adapterPkg = state.adapterPackage
                        if (adapterPkg != null) {
                            val err = withContext(Dispatchers.IO) {
                                moduleRuntime.store.saveAdapterSource(adapterPkg, source.toByteArray(Charsets.UTF_8))
                            }
                            saving = false
                            if (err != null) {
                                errorMsg = err
                            } else {
                                onSaved(adapterPkg)
                            }
                            return@launch
                        }
                        val result = withContext(Dispatchers.IO) {
                            val bytes = source.toByteArray(Charsets.UTF_8)
                            val bId = state.builtinId
                            if (bId != null) {
                                moduleRuntime.store.saveBuiltinSource(bId, bytes)
                            } else {
                                moduleRuntime.store.installPythonBytes(bytes)
                            }
                        }
                        when (result) {
                            is ModuleInstallResult.Error -> {
                                errorMsg = result.message
                                saving = false
                            }
                            is ModuleInstallResult.Success -> {
                                withContext(Dispatchers.IO) {
                                    moduleRuntime.onModuleInstalled(result.config.id, globalPrefix)
                                }
                                saving = false
                                onSaved(result.config.name)
                            }
                        }
                    }
                }
            ) {
                Text(stringResource(R.string.modules_save))
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) {
                Text(stringResource(R.string.commands_cancel))
            }
        }
    )
}

internal fun queryDisplayName(context: Context, uri: Uri): String? =
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
    } catch (_: Exception) {
        null
    }
