package com.anonymousx97.ophis.backup

import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.manager.RamPolicy
import com.anonymousx97.ophis.manager.SecurityGuard
import com.anonymousx97.ophis.module.ModuleLimits
import com.anonymousx97.ophis.module.ModuleStore
import org.json.JSONArray
import org.json.JSONObject

/** Snapshots and restores non-secret app settings (excluding `dev_mode.xml` and `service_died_at`). */
internal object BackupSettingsCodec {

    fun snapshot(
        commandManager: CommandManager,
        securityGuard: SecurityGuard,
        ramPolicy: RamPolicy,
        dumpHelperEnabled: Boolean
    ): JSONObject {
        val obj = JSONObject()
        val prefixesArr = JSONArray()
        commandManager.getTriggerPrefixes().forEach { prefixesArr.put(it) }
        obj.put("trigger_prefixes", prefixesArr)
        obj.put("closing_trigger", commandManager.getClosingTrigger())
        obj.put("allowed_apps", JSONArray(securityGuard.getAllowedApps().sorted()))
        obj.put("disabled_builtins", JSONArray(securityGuard.getDisabledBuiltIns().sorted()))
        obj.put("global_builtins", JSONArray(securityGuard.getGlobalBuiltIns().sorted()))

        val builtInIds = HashSet<String>().apply {
            addAll(ModuleStore.DEFAULT_BUILTINS.keys)
            addAll(securityGuard.getDisabledBuiltIns())
            addAll(securityGuard.getGlobalBuiltIns())
        }
        val policies = JSONObject()
        for (id in builtInIds.sorted()) {
            val follow = securityGuard.isBuiltInFollowAllowlist(id)
            val apps = securityGuard.getBuiltInApps(id)
            if (follow && apps.isEmpty()) continue
            val pObj = JSONObject()
            pObj.put("follow_allowlist", follow)
            pObj.put("apps", JSONArray(apps.sorted()))
            policies.put(id, pObj)
        }
        obj.put("builtin_policies", policies)

        obj.put("deferred_notifications_enabled", securityGuard.isDeferredNotificationsEnabled())
        obj.put("commands_paused", securityGuard.isCommandsPaused())
        obj.put("tasks_paused", securityGuard.isTasksPaused())
        obj.put("ram_max_mb", ramPolicy.getMaxRamMb())
        obj.put("ram_large_threshold_mb", ramPolicy.getLargeThresholdMb())
        obj.put("ram_clear_on_lock", ramPolicy.isClearOnLockEnabled())
        obj.put("dump_helper_notif", dumpHelperEnabled)
        return obj
    }

    fun apply(
        obj: JSONObject,
        commandManager: CommandManager,
        securityGuard: SecurityGuard,
        ramPolicy: RamPolicy,
        setDumpHelperEnabled: (Boolean) -> Unit
    ) {
        obj.optJSONArray("trigger_prefixes")?.let { arr ->
            val prefixes = arr.toStringList().filter { ModuleLimits.isValidTriggerPrefix(it) }
            if (prefixes.isNotEmpty()) commandManager.setTriggerPrefixes(prefixes)
        }
        obj.optString("closing_trigger", "").takeIf { ModuleLimits.isValidTriggerPrefix(it) }?.let {
            commandManager.setClosingTrigger(it)
        }
        obj.optJSONArray("allowed_apps")?.let { arr ->
            securityGuard.setAllowedApps(arr.toStringList().filter { ModuleLimits.isValidPackageName(it) }.toSet())
        }
        obj.optJSONArray("disabled_builtins")?.let { arr ->
            val incoming = arr.toStringList().filter { ModuleLimits.isValidModuleId(it) }.toSet()
            val current = securityGuard.getDisabledBuiltIns()
            for (id in current) if (id !in incoming) securityGuard.setBuiltInEnabled(id, true)
            for (id in incoming) securityGuard.setBuiltInEnabled(id, false)
        }
        obj.optJSONArray("global_builtins")?.let { arr ->
            val incoming = arr.toStringList().filter { ModuleLimits.isValidModuleId(it) }.toSet()
            val current = securityGuard.getGlobalBuiltIns()
            for (id in current) if (id !in incoming) securityGuard.setBuiltInGlobal(id, false)
            for (id in incoming) securityGuard.setBuiltInGlobal(id, true)
        }
        obj.optJSONObject("builtin_policies")?.let { policies ->
            val keys = policies.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                if (!ModuleLimits.isValidModuleId(id)) continue
                val pObj = policies.optJSONObject(id) ?: continue
                if (pObj.has("follow_allowlist")) {
                    securityGuard.setBuiltInFollowAllowlist(id, pObj.optBoolean("follow_allowlist", true))
                }
                pObj.optJSONArray("apps")?.let { appsArr ->
                    val pkgs = appsArr.toStringList().filter { ModuleLimits.isValidPackageName(it) }.toSet()
                    securityGuard.setBuiltInApps(id, pkgs)
                }
            }
        }
        if (obj.has("deferred_notifications_enabled")) {
            securityGuard.setDeferredNotificationsEnabled(obj.optBoolean("deferred_notifications_enabled", true))
        }
        if (obj.has("commands_paused")) {
            securityGuard.setCommandsPaused(obj.optBoolean("commands_paused", false))
        }
        if (obj.has("tasks_paused")) {
            securityGuard.setTasksPaused(obj.optBoolean("tasks_paused", false))
        }
        if (obj.has("ram_max_mb")) {
            ramPolicy.setMaxRamMb(obj.optInt("ram_max_mb", RamPolicy.DEFAULT_MAX_RAM_MB))
        }
        if (obj.has("ram_large_threshold_mb")) {
            ramPolicy.setLargeThresholdMb(obj.optInt("ram_large_threshold_mb", RamPolicy.DEFAULT_LARGE_THRESHOLD_MB))
        }
        if (obj.has("ram_clear_on_lock")) {
            ramPolicy.setClearOnLockEnabled(obj.optBoolean("ram_clear_on_lock", false))
        }
        if (obj.has("dump_helper_notif")) {
            setDumpHelperEnabled(obj.optBoolean("dump_helper_notif", false))
        }
        // Safety default: always force Global Pause ON after restore so scripts don't fire before review.
        securityGuard.setPaused(true)
    }

    private fun JSONArray.toStringList(): List<String> {
        val out = ArrayList<String>(length())
        for (i in 0 until length()) {
            val s = optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }
}
