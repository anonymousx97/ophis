package com.anonymousx97.rei.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.dev.RegisteredTestMeta
import com.anonymousx97.rei.dev.TestRegistry
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateCard
import com.anonymousx97.rei.ui.components.SlateDivider
import com.anonymousx97.rei.ui.components.SlateTextField
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Dynamic, manual-only Developer Tester dialog combining Kotlin ([TestRegistry]) and Python
 * (`@sdk.testing.register`) tests grouped by `group`.
 *
 * No test is ever auto-run; controls are generated from each test's declared arg schema.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DevTesterDialog(
    app: ReiApp,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val rhythm = LocalSlateRhythm.current
    val scope = rememberCoroutineScope()

    var pythonTests by remember { mutableStateOf<List<RegisteredTestMeta>>(emptyList()) }
    var loadingPython by remember { mutableStateOf(true) }
    var output by remember { mutableStateOf("") }
    var runningId by remember { mutableStateOf<String?>(null) }

    val kotlinTests = remember { TestRegistry.list() }
    val allTests = remember(kotlinTests, pythonTests) { kotlinTests + pythonTests }
    val groups = remember(allTests) { allTests.map { it.group }.distinct() }
    var selectedGroup by remember(groups) { mutableStateOf(groups.firstOrNull().orEmpty()) }

    val argValues = remember { mutableStateMapOf<String, String>() }

    LaunchedEffect(app) {
        loadingPython = true
        val raw = withContext(app.backendDispatcher) {
            if (app.pythonHost.isStarted()) app.pythonHost.listTests() else null
        }
        pythonTests = TestRegistry.parsePythonTestsJson(raw)
        loadingPython = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Developer Tester") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Manual-only registry (${kotlinTests.size} kt, ${pythonTests.size} py)" +
                        if (loadingPython) " · loading Python…" else "",
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (groups.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        groups.forEach { group ->
                            FilterChip(
                                selected = selectedGroup == group,
                                onClick = { selectedGroup = group },
                                label = { Text(group, fontSize = rhythm.captionSize) }
                            )
                        }
                    }
                }
                val visibleTests = allTests.filter { it.group == selectedGroup }
                visibleTests.forEach { test ->
                    SlateCard {
                        Text(
                            text = test.title,
                            fontSize = rhythm.bodySize,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${test.source} · ${test.id}",
                            fontSize = rhythm.captionSize,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (test.args.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            SlateDivider()
                            Spacer(modifier = Modifier.height(6.dp))
                            test.args.forEach { (key, spec) ->
                                val stateKey = "${test.id}::$key"
                                val current = argValues[stateKey] ?: (spec.defaultValue?.toString().orEmpty())
                                when (spec.type) {
                                    "bool" -> Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(spec.label, fontSize = rhythm.captionSize, modifier = Modifier.weight(1f))
                                        Switch(
                                            checked = current.equals("true", ignoreCase = true),
                                            onCheckedChange = { argValues[stateKey] = it.toString() }
                                        )
                                    }
                                    "choice" -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(spec.label, fontSize = rhythm.captionSize)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            spec.choices.forEach { choice ->
                                                FilterChip(
                                                    selected = current == choice,
                                                    onClick = { argValues[stateKey] = choice },
                                                    label = { Text(choice, fontSize = rhythm.captionSize) }
                                                )
                                            }
                                        }
                                    }
                                    "int" -> SlateTextField(
                                        value = current,
                                        onValueChange = { argValues[stateKey] = it.filter { ch -> ch.isDigit() || ch == '-' } },
                                        label = { Text(spec.label) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    else -> SlateTextField(
                                        value = current,
                                        onValueChange = { argValues[stateKey] = it },
                                        label = { Text(spec.label) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                if (runningId != null) return@Button
                                runningId = test.id
                                output = "Running ${test.id}…"
                                val payload = JSONObject()
                                test.args.forEach { (key, spec) ->
                                    val rawVal = argValues["${test.id}::$key"] ?: (spec.defaultValue?.toString().orEmpty())
                                    when (spec.type) {
                                        "bool" -> payload.put(key, rawVal.equals("true", ignoreCase = true))
                                        "int" -> payload.put(key, rawVal.toIntOrNull() ?: 0)
                                        else -> payload.put(key, rawVal)
                                    }
                                }
                                scope.launch {
                                    val res = withContext(app.backendDispatcher) {
                                        if (test.source == "kotlin") {
                                            TestRegistry.run(context, app, test.id, payload)
                                        } else {
                                            app.pythonHost.runTest(test.id, payload.toString())
                                        }
                                    }
                                    output = formatTestOutput(res)
                                    runningId = null
                                }
                            },
                            enabled = runningId == null,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (runningId == test.id) "Running…" else "Run")
                        }
                    }
                }
                if (output.isNotEmpty()) {
                    SlateDivider()
                    SelectionContainer {
                        Text(
                            text = output,
                            fontSize = rhythm.captionSize,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

private fun formatTestOutput(raw: String?): String {
    if (raw.isNullOrBlank()) return "(no response)"
    return try {
        JSONObject(raw).toString(2)
    } catch (_: Exception) {
        raw
    }
}
