package com.anonymousx97.rei.ui.console

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.manager.DumpRecord
import com.anonymousx97.rei.ui.components.LocalSlateRhythm
import com.anonymousx97.rei.ui.components.SlateTextField
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Converts a [DumpRecord]'s compact JSON-lines content into the `sdk.screen.parse_snapshot`
 * schema and supports offline node filtering without touching the live screen.
 */
internal object DumpReplayHelper {

    fun toSnapshotJson(record: DumpRecord): String {
        val nodes = JSONArray()
        var pkg = record.packageName
        var truncated = record.truncated
        for (line in record.content.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val obj = try {
                JSONObject(trimmed)
            } catch (_: Exception) {
                continue
            }
            if (obj.optString("type") == "dump") {
                pkg = obj.optString("pkg", pkg).ifBlank { pkg }
                truncated = obj.optBoolean("truncated", truncated)
                continue
            }
            val flags = HashSet<String>()
            obj.optJSONArray("f")?.let { arr ->
                for (i in 0 until arr.length()) flags.add(arr.optString(i))
            }
            val b = obj.optJSONArray("b")
            val bounds = JSONObject().apply {
                put("left", b?.optInt(0, 0) ?: 0)
                put("top", b?.optInt(1, 0) ?: 0)
                put("right", b?.optInt(2, 0) ?: 0)
                put("bottom", b?.optInt(3, 0) ?: 0)
            }
            val node = JSONObject().apply {
                put("depth", obj.optInt("d", 0))
                if (obj.has("ref")) put("ref", obj.optInt("ref"))
                if (obj.has("p")) put("parent", obj.optInt("p"))
                if (obj.has("id")) put("id", obj.optString("id"))
                if (obj.has("cls")) put("class", obj.optString("cls"))
                put("pkg", obj.optString("pkg", pkg))
                if (obj.has("text")) put("text", obj.optString("text"))
                if (obj.has("desc")) put("desc", obj.optString("desc"))
                if (obj.has("hint")) put("hint", obj.optString("hint"))
                put("bounds", bounds)
                obj.optJSONArray("a")?.let { put("actions", it) }
                put("clickable", "click" in flags)
                put("longClickable", "long" in flags)
                put("editable", "edit" in flags)
                put("scrollable", "scroll" in flags)
                put("focusable", "focusable" in flags)
                put("focused", "focused" in flags)
                put("checkable", "checkable" in flags)
                put("checked", "checked" in flags)
                put("selected", "selected" in flags)
                put("password", "password" in flags)
                put("visible", "invisible" !in flags)
                put("enabled", "disabled" !in flags)
            }
            nodes.put(node)
        }
        return JSONObject()
            .put("package", pkg)
            .put("count", nodes.length())
            .put("truncated", truncated)
            .put("nodes", nodes)
            .toString()
    }

    fun filterNodes(record: DumpRecord, query: String): String {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return "Enter a view_id, text, desc, hint, or class substring."
        val matches = ArrayList<String>()
        for (line in record.content.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.contains("\"type\":\"dump\"")) continue
            if (trimmed.lowercase().contains(needle)) matches.add(trimmed)
        }
        return if (matches.isEmpty()) {
            "No nodes match \"$query\"."
        } else {
            "${matches.size} match(es):\n" + matches.take(40).joinToString("\n")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DumpReplayDialog(
    app: ReiApp,
    record: DumpRecord,
    onDismiss: () -> Unit
) {
    val rhythm = LocalSlateRhythm.current
    val scope = rememberCoroutineScope()
    val adapters = remember(app) { app.moduleRuntime.store.listAdapters().map { it.packageName } }
    var selectedAdapter by remember {
        mutableStateOf(
            adapters.firstOrNull { it == record.packageName } ?: adapters.firstOrNull().orEmpty()
        )
    }
    var filterQuery by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Replay dump") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${record.packageName} · ${record.nodeCount} nodes (read-only offline)",
                    fontSize = rhythm.captionSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (adapters.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        adapters.forEach { pkg ->
                            FilterChip(
                                selected = selectedAdapter == pkg,
                                onClick = { selectedAdapter = pkg },
                                label = { Text(pkg, fontSize = rhythm.captionSize) }
                            )
                        }
                    }
                    Button(
                        onClick = {
                            if (running || selectedAdapter.isBlank()) return@Button
                            running = true
                            output = "Running $selectedAdapter.extract_context…"
                            scope.launch {
                                val res = withContext(app.backendDispatcher) {
                                    val snapJson = DumpReplayHelper.toSnapshotJson(record)
                                    val raw = app.pythonHost.callAdapter(selectedAdapter, "extract_context", snapJson)
                                    formatJsonPretty(raw)
                                }
                                output = res
                                running = false
                            }
                        },
                        enabled = !running && selectedAdapter.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Run extract_context")
                    }
                }
                SlateTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    placeholder = { Text("Filter view_id / text / class") },
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = { output = DumpReplayHelper.filterNodes(record, filterQuery) }
                ) {
                    Text("Filter nodes locally")
                }
                if (output.isNotEmpty()) {
                    SelectionContainer {
                        Text(
                            text = output,
                            fontSize = rhythm.captionSize,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp)
                                .verticalScroll(rememberScrollState())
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

private fun formatJsonPretty(raw: String?): String {
    if (raw.isNullOrBlank()) return "(null / no context extracted)"
    return try {
        JSONObject(raw).toString(2)
    } catch (_: Exception) {
        raw
    }
}
