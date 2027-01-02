package com.anonymousx97.rei.module

import com.anonymousx97.rei.manager.LogBuffer
import com.anonymousx97.rei.session.TriggerMatchMode
import org.json.JSONObject

/** Parses reload JSON payloads from Python `sdk.loader` and emits verbose file status logs. */
internal object ModuleIndexParser {

    fun logLoadedFilesVerbose(obj: JSONObject, diverged: Set<String>, errorKeys: Set<String>) {
        val failedStems = errorKeys.map { it.substringAfter(':', it) }.toSet()
        for ((bucketKey, dirName) in listOf("builtins" to ModuleStore.BUILTINS_DIR, "plugins" to ModuleStore.PLUGINS_DIR)) {
            val arr = obj.optJSONArray(bucketKey) ?: continue
            val bundled = ArrayList<String>()
            val divergedLoaded = ArrayList<String>()
            val userLoaded = ArrayList<String>()
            val disabled = ArrayList<String>()
            val rejected = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val file = item.optString("file", "").ifBlank { "${item.optString("id", "?")}.py" }
                val id = item.optString("id", "")
                val rel = "$dirName/$file"
                val loaded = item.optBoolean("loaded", false)
                val enabled = item.optBoolean("enabled", true)
                when {
                    !enabled -> disabled.add(file)
                    !loaded || id in failedStems || file.removeSuffix(".py") in failedStems -> rejected.add(file)
                    dirName == ModuleStore.BUILTINS_DIR && rel in diverged -> divergedLoaded.add(file)
                    dirName == ModuleStore.BUILTINS_DIR -> bundled.add(file)
                    else -> userLoaded.add(file)
                }
            }
            if (bundled.isNotEmpty()) LogBuffer.logVerbose("Modules", "$bucketKey [bundled]: ${bundled.joinToString(", ")}")
            if (divergedLoaded.isNotEmpty()) LogBuffer.logVerbose("Modules", "$bucketKey [diverged]: ${divergedLoaded.joinToString(", ")}")
            if (userLoaded.isNotEmpty()) LogBuffer.logVerbose("Modules", "$bucketKey [user]: ${userLoaded.joinToString(", ")}")
            if (disabled.isNotEmpty()) LogBuffer.logVerbose("Modules", "$bucketKey [disabled]: ${disabled.joinToString(", ")}")
            if (rejected.isNotEmpty()) LogBuffer.logVerbose("Modules", "$bucketKey [rejected]: ${rejected.joinToString(", ")}")
        }
        obj.optJSONArray("adapters")?.let { arr ->
            val bundled = ArrayList<String>()
            val divergedAdapters = ArrayList<String>()
            val user = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val pkg = arr.optString(i, "")
                if (pkg.isEmpty()) continue
                val file = "$pkg.py"
                val rel = "${ModuleStore.ADAPTERS_DIR}/$file"
                when {
                    rel in diverged -> divergedAdapters.add(file)
                    pkg in ModuleStore.DEFAULT_BUNDLED_ADAPTERS -> bundled.add(file)
                    else -> user.add(file)
                }
            }
            if (bundled.isNotEmpty()) LogBuffer.logVerbose("Modules", "adapters [bundled]: ${bundled.joinToString(", ")}")
            if (divergedAdapters.isNotEmpty()) LogBuffer.logVerbose("Modules", "adapters [diverged]: ${divergedAdapters.joinToString(", ")}")
            if (user.isNotEmpty()) LogBuffer.logVerbose("Modules", "adapters [user]: ${user.joinToString(", ")}")
        }
        obj.optJSONArray("tasks")?.let { arr ->
            val tasks = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val file = item.optString("file", "")
                if (file.isNotEmpty()) tasks.add(file)
            }
            if (tasks.isNotEmpty()) LogBuffer.logVerbose("Modules", "tasks [user]: ${tasks.joinToString(", ")}")
        }
    }

    fun parseLoadedIds(obj: JSONObject): HashSet<String> {
        val loadedIds = HashSet<String>()
        for (bucketKey in listOf("builtins", "plugins")) {
            val arr = obj.optJSONArray(bucketKey) ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id", "").trim()
                if (id.isNotEmpty() && item.optBoolean("loaded", false)) loadedIds.add(id)
            }
        }
        return loadedIds
    }

    fun parseTriggers(obj: JSONObject): ArrayList<ModuleCommandMatch> {
        val out = ArrayList<ModuleCommandMatch>()
        val trigArr = obj.optJSONArray("triggers") ?: return out
        for (i in 0 until trigArr.length()) {
            val t = trigArr.optJSONObject(i) ?: continue
            val cmdId = t.optString("cmd_id", "")
            val modId = t.optString("module_id", "")
            val cmd = t.optString("cmd", "")
            val trig = t.optString("trigger", "")
            if (cmdId.isEmpty() || modId.isEmpty() || trig.isEmpty()) continue
            out.add(
                ModuleCommandMatch(
                    cmdId = cmdId,
                    moduleId = modId,
                    commandName = cmd,
                    trigger = trig,
                    isBuiltin = t.optBoolean("is_builtin", false),
                    packageName = t.optString("package", "*").ifBlank { "*" },
                    prefix = t.optString("prefix", ""),
                    usesGlobalPrefix = t.optBoolean("uses_global_prefix", false),
                    suffix = t.optNonNullString("suffix"),
                    matchMode = when (t.optString("match", "end").lowercase()) {
                        "start" -> TriggerMatchMode.START
                        "exact" -> TriggerMatchMode.EXACT
                        "any" -> TriggerMatchMode.ANY
                        else -> TriggerMatchMode.END
                    },
                    autoClear = t.optBoolean("auto_clear", true)
                )
            )
        }
        return out
    }

    fun parseEvents(obj: JSONObject): HashMap<String, MutableSet<String>> {
        val out = HashMap<String, MutableSet<String>>()
        val evObj = obj.optJSONObject("events") ?: return out
        val pkgKeys = evObj.keys()
        while (pkgKeys.hasNext()) {
            val pkg = pkgKeys.next()
            val arr = evObj.optJSONArray(pkg) ?: continue
            val set = out.getOrPut(pkg) { HashSet() }
            for (i in 0 until arr.length()) {
                val evName = arr.optString(i, "").trim()
                if (evName.isNotEmpty()) set.add(evName)
            }
        }
        return out
    }
}

internal fun JSONObject.optNonNullString(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name, "").takeIf { it.isNotEmpty() }
