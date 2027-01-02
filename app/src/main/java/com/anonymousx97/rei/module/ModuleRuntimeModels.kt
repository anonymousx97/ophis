package com.anonymousx97.rei.module

import com.anonymousx97.rei.manager.LogBuffer
import com.anonymousx97.rei.py.PythonWorkerClient
import com.anonymousx97.rei.session.TriggerMatchMode
import com.anonymousx97.rei.session.TriggerSpan
import org.json.JSONObject

internal data class ModuleCommandMatch(
    val cmdId: String,
    val moduleId: String,
    val commandName: String,
    val trigger: String,
    val isBuiltin: Boolean = false,
    val packageName: String = "*",
    val prefix: String = "",
    val usesGlobalPrefix: Boolean = false,
    val suffix: String? = null,
    val matchMode: TriggerMatchMode = TriggerMatchMode.END,
    val autoClear: Boolean = true,
    val span: TriggerSpan? = null
)

sealed class ModuleCommandResult {
    data class Output(val text: String?, val acted: Boolean = false) : ModuleCommandResult()
    data class Failed(val autoPaused: Boolean, val reason: String) : ModuleCommandResult()
    object Blocked : ModuleCommandResult()
}

internal data class DepInstallPlan(
    val ok: Boolean,
    val requested: List<String>,
    val deps: List<String>,
    val totalBytes: Long,
    val errors: List<String>
)

internal fun formatTriggerMapLines(triggers: List<ModuleCommandMatch>): List<String> {
    if (triggers.isEmpty()) return listOf("Triggers: (none)")
    val grouped = LinkedHashMap<Pair<String, String?>, MutableList<ModuleCommandMatch>>()
    val sorted = triggers.sortedWith(
        compareBy<ModuleCommandMatch> { it.prefix }
            .thenBy { if (it.suffix.isNullOrEmpty()) 0 else 1 }
            .thenBy { it.suffix.orEmpty() }
            .thenBy { if (it.isBuiltin) 0 else 1 }
            .thenBy { it.commandName }
    )
    for (t in sorted) {
        grouped.getOrPut(t.prefix to t.suffix) { ArrayList() }.add(t)
    }
    val lines = ArrayList<String>()
    for ((key, items) in grouped) {
        val (pfx, sfx) = key
        val header = if (sfx.isNullOrEmpty()) "Trigger [$pfx]:" else "Trigger [$pfx] ... [$sfx]:"
        lines.add(header)
        val builtins = items.filter { it.isBuiltin }.map { it.commandName }.distinct()
        val users = items.filter { !it.isBuiltin }.map {
            if (it.moduleId == it.commandName) it.commandName else "${it.commandName} (${it.moduleId})"
        }.distinct()
        if (builtins.isNotEmpty()) lines.add("  builtins: ${builtins.joinToString(", ")}")
        if (users.isNotEmpty()) lines.add("  user: ${users.joinToString(", ")}")
    }
    return lines
}

internal object ModuleDepsHelper {
    fun previewReqs(pythonHost: PythonWorkerClient, reqs: List<String>): DepInstallPlan {
        if (reqs.isEmpty()) return DepInstallPlan(false, emptyList(), emptyList(), 0L, listOf("No package specified"))
        val raw = pythonHost.previewReqs(reqs)
            ?: return DepInstallPlan(false, emptyList(), emptyList(), 0L, listOf("Python resolver unavailable"))
        return try {
            val obj = JSONObject(raw)
            fun readLabels(key: String): List<String> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val n = item.optString("name", "")
                        val v = item.optString("version", "")
                        if (n.isNotEmpty()) add(if (v.isNotEmpty()) "$n $v" else n)
                    }
                }
            }
            val errs = obj.optJSONArray("errors")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }
            }.orEmpty()
            DepInstallPlan(
                ok = obj.optBoolean("ok", false),
                requested = readLabels("requested"),
                deps = readLabels("deps"),
                totalBytes = obj.optLong("total_bytes", 0L),
                errors = errs
            )
        } catch (e: Exception) {
            LogBuffer.log("Modules", "previewReqs invalid json (${e.javaClass.simpleName})")
            DepInstallPlan(false, emptyList(), emptyList(), 0L, listOf("Invalid resolver response"))
        }
    }

    fun installReqs(pythonHost: PythonWorkerClient, reqs: List<String>): Pair<Boolean, String> {
        if (reqs.isEmpty()) return true to "No requirements declared"
        val raw = pythonHost.installReqs(reqs) ?: return false to "Python installer unavailable"
        return try {
            val obj = JSONObject(raw)
            val ok = obj.optBoolean("ok", false)
            val installedArr = obj.optJSONArray("installed")
            val errorsArr = obj.optJSONArray("errors")
            val installed = buildList {
                if (installedArr != null) {
                    for (i in 0 until installedArr.length()) add(installedArr.optString(i))
                }
            }
            val errors = buildList {
                if (errorsArr != null) {
                    for (i in 0 until errorsArr.length()) add(errorsArr.optString(i))
                }
            }
            val msg = when {
                ok && installed.isNotEmpty() -> "Installed: ${installed.joinToString(", ")}"
                ok -> "Requirements already satisfied"
                errors.isNotEmpty() -> errors.joinToString("; ")
                else -> "Install failed"
            }
            ok to msg
        } catch (e: Exception) {
            LogBuffer.log("Modules", "installReqs invalid json (${e.javaClass.simpleName})")
            false to "Invalid installer response"
        }
    }
}
