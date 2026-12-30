package com.anonymousx97.rei.ui.modules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.R
import com.anonymousx97.rei.module.ModuleEnvStore
import com.anonymousx97.rei.module.ModuleLimits
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.components.SlateTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reusable encrypted env editor for both plugins and standalone tasks.
 * All Keystore reads/writes run on [Dispatchers.IO].
 */
@Composable
internal fun ModuleEnvDialog(
    title: String,
    moduleId: String,
    declaredKeys: List<String>,
    envStore: ModuleEnvStore,
    onDismiss: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    val scope = rememberCoroutineScope()

    var storedKeys by remember(moduleId) { mutableStateOf<List<String>>(emptyList()) }
    var draftsByKey by remember(moduleId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var revealedKeys by remember(moduleId) { mutableStateOf<Set<String>>(emptySet()) }
    var newKey by remember(moduleId) { mutableStateOf("") }
    var newValue by remember(moduleId) { mutableStateOf("") }
    var errorMsg by remember(moduleId) { mutableStateOf<String?>(null) }

    val reload: suspend (String?) -> Unit = { resetKey ->
        val loaded = withContext(Dispatchers.IO) {
            val existing = envStore.listKeys(moduleId)
            val allKeys = (declaredKeys + existing).distinct().sorted()
            val map = LinkedHashMap<String, String>(allKeys.size)
            for (k in allKeys) {
                envStore.get(moduleId, k)?.let { map[k] = it }
            }
            existing to map
        }
        storedKeys = loaded.first
        val updatedDrafts = LinkedHashMap(draftsByKey)
        for ((k, v) in loaded.second) {
            if (k == resetKey || k !in updatedDrafts) updatedDrafts[k] = v
        }
        if (resetKey != null && resetKey !in loaded.second) {
            updatedDrafts[resetKey] = ""
        }
        draftsByKey = updatedDrafts
    }

    LaunchedEffect(moduleId, declaredKeys) { reload(null) }

    val allKeys = remember(declaredKeys, storedKeys) {
        (declaredKeys + storedKeys).distinct().sorted()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Env · $title") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Stored encrypted on your device. Scripts can read these values, not change them.",
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (allKeys.isEmpty()) {
                    Text(
                        text = "No env variables yet.",
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                for (key in allKeys) {
                    val isSet = key in storedKeys
                    val isDeclared = key in declaredKeys
                    val isRevealed = key in revealedKeys
                    val draft = draftsByKey[key].orEmpty()

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = key,
                                fontSize = rhythm.bodySize,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (isSet) "set" else if (isDeclared) "missing" else "unset",
                                fontSize = rhythm.captionSize,
                                color = if (isSet) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SlateTextField(
                                value = draft,
                                onValueChange = { next ->
                                    draftsByKey = draftsByKey + (key to next.take(ModuleEnvStore.MAX_VALUE_CHARS))
                                    errorMsg = null
                                },
                                placeholder = { Text(if (isSet) "••••••" else "Value") },
                                singleLine = true,
                                visualTransformation = if (isRevealed) VisualTransformation.None else PasswordVisualTransformation(),
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    revealedKeys = if (isRevealed) revealedKeys - key else revealedKeys + key
                                }
                            ) {
                                Text(if (isRevealed) "Hide" else "Show", fontSize = rhythm.captionSize)
                            }
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            envStore.set(moduleId, key, draft)
                                        }
                                        if (ok) reload(key) else errorMsg = "Could not save $key"
                                    }
                                }
                            ) {
                                Text("Save", fontSize = rhythm.captionSize)
                            }
                            if (isSet) {
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { envStore.delete(moduleId, key) }
                                            reload(key)
                                        }
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete $key",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                SlateDivider()
                Text(
                    text = "Add variable",
                    fontSize = rhythm.bodySize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                SlateTextField(
                    value = newKey,
                    onValueChange = { newKey = it.take(64); errorMsg = null },
                    label = { Text("Key (e.g. API_KEY)") },
                    singleLine = true
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SlateTextField(
                        value = newValue,
                        onValueChange = { newValue = it.take(ModuleEnvStore.MAX_VALUE_CHARS); errorMsg = null },
                        label = { Text("Value") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            val k = newKey.trim()
                            if (!ModuleLimits.isValidEnvKey(k)) {
                                errorMsg = "Invalid key name"
                                return@TextButton
                            }
                            val v = newValue
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { envStore.set(moduleId, k, v) }
                                if (ok) {
                                    newKey = ""
                                    newValue = ""
                                    reload(k)
                                } else {
                                    errorMsg = "Could not save $k"
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Add", fontSize = rhythm.captionSize)
                    }
                }

                errorMsg?.let { msg ->
                    Text(text = msg, fontSize = rhythm.captionSize, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.modules_close))
            }
        }
    )
}
