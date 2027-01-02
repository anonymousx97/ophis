package com.anonymousx97.rei.module

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists UI overrides (`enabled`, `apps`, `triggers`) separately from `.py`
 * plugin files, and stores non-sensitive runtime status flags (`auto_paused`, `error_count`,
 * fixed reason key) + `PREF_REVISION`. Full Python tracebacks stay in RAM inside [ModuleRuntime].
 */
class ModuleOverridesStore(
    private val overridesPrefs: SharedPreferences,
    private val runtimePrefs: SharedPreferences
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(OVERRIDES_PREFS_NAME, Context.MODE_PRIVATE),
        context.applicationContext.getSharedPreferences(RUNTIME_PREFS_NAME, Context.MODE_PRIVATE)
    )

    companion object {
        const val OVERRIDES_PREFS_NAME = "module_overrides"
        const val RUNTIME_PREFS_NAME = "module_runtime"
        const val PREF_REVISION = "modules_revision"
        private const val PREFIX_OVERRIDE = "ov:"
        private const val PREFIX_AUTO_PAUSED = "ap:"
        private const val PREFIX_ERROR_COUNT = "ec:"
        private const val PREFIX_ERROR_REASON = "er:"
    }

    fun getOverride(moduleId: String): ModuleOverride? {
        if (!ModuleLimits.isValidModuleId(moduleId)) return null
        val raw = try {
            overridesPrefs.getString(PREFIX_OVERRIDE + moduleId, null)
        } catch (_: Exception) {
            return null
        } ?: return null
        return try {
            val obj = JSONObject(raw)
            val enabled = if (obj.has("enabled") && !obj.isNull("enabled")) {
                obj.opt("enabled") as? Boolean
            } else {
                null
            }
            val apps = if (obj.has("apps") && !obj.isNull("apps")) {
                val arr = obj.optJSONArray("apps") ?: return null
                val set = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    val pkg = arr.optString(i, "").trim()
                    if (ModuleLimits.isValidPackageName(pkg)) set.add(pkg)
                }
                set
            } else {
                null
            }
            val triggers = if (obj.has("triggers") && !obj.isNull("triggers")) {
                val arr = obj.optJSONArray("triggers") ?: return null
                val list = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    val trig = arr.optString(i, "").trim()
                    if (ModuleLimits.isValidTriggerPrefix(trig)) list.add(trig)
                    if (list.size >= ModuleLimits.MAX_TRIGGERS) break
                }
                list.toList()
            } else {
                null
            }
            val maxActionsPerMin = if (obj.has("max_actions_per_min") && !obj.isNull("max_actions_per_min")) {
                obj.optInt("max_actions_per_min", ModuleLimits.DEFAULT_MAX_ACTIONS_PER_MIN)
                    .coerceIn(0, ModuleLimits.MAX_ACTIONS_PER_MIN_CAP)
            } else {
                null
            }
            ModuleOverride(
                enabled = enabled,
                apps = apps,
                triggers = triggers,
                maxActionsPerMin = maxActionsPerMin
            ).takeUnless { it.isEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun setOverride(moduleId: String, override: ModuleOverride?) {
        if (!ModuleLimits.isValidModuleId(moduleId)) return
        val key = PREFIX_OVERRIDE + moduleId
        if (override == null || override.isEmpty()) {
            overridesPrefs.edit().remove(key).apply()
            return
        }
        val obj = JSONObject()
        override.enabled?.let { obj.put("enabled", it) }
        override.apps?.let { apps ->
            val arr = JSONArray()
            apps.filter { ModuleLimits.isValidPackageName(it) }.sorted().forEach { arr.put(it) }
            obj.put("apps", arr)
        }
        override.triggers?.let { triggers ->
            val arr = JSONArray()
            triggers.filter { ModuleLimits.isValidTriggerPrefix(it) }
                .distinct()
                .take(ModuleLimits.MAX_TRIGGERS)
                .forEach { arr.put(it) }
            obj.put("triggers", arr)
        }
        override.maxActionsPerMin?.let { limit ->
            obj.put("max_actions_per_min", limit.coerceIn(0, ModuleLimits.MAX_ACTIONS_PER_MIN_CAP))
        }
        overridesPrefs.edit().putString(key, obj.toString()).apply()
    }

    @Synchronized
    fun clearOverride(moduleId: String) {
        if (!ModuleLimits.isValidModuleId(moduleId)) return
        overridesPrefs.edit().remove(PREFIX_OVERRIDE + moduleId).apply()
    }

    @Synchronized
    fun listAllOverrideIds(): List<String> {
        val all = try {
            overridesPrefs.all
        } catch (_: Exception) {
            return emptyList()
        }
        return all.keys
            .filter { it.startsWith(PREFIX_OVERRIDE) }
            .map { it.removePrefix(PREFIX_OVERRIDE) }
            .filter { ModuleLimits.isValidModuleId(it) }
            .sorted()
    }

    fun getPersistedErrorState(moduleId: String): ModuleErrorState {
        if (!ModuleLimits.isValidModuleId(moduleId)) return ModuleErrorState()
        return try {
            ModuleErrorState(
                consecutiveErrors = runtimePrefs.getInt(PREFIX_ERROR_COUNT + moduleId, 0)
                    .coerceAtLeast(0),
                autoPaused = runtimePrefs.getBoolean(PREFIX_AUTO_PAUSED + moduleId, false),
                reason = runtimePrefs.getString(PREFIX_ERROR_REASON + moduleId, null)
            )
        } catch (_: Exception) {
            ModuleErrorState()
        }
    }

    @Synchronized
    fun setPersistedErrorState(moduleId: String, state: ModuleErrorState) {
        if (!ModuleLimits.isValidModuleId(moduleId)) return
        val editor = runtimePrefs.edit()
        if (!state.autoPaused && state.consecutiveErrors == 0 && state.reason == null) {
            editor
                .remove(PREFIX_AUTO_PAUSED + moduleId)
                .remove(PREFIX_ERROR_COUNT + moduleId)
                .remove(PREFIX_ERROR_REASON + moduleId)
        } else {
            editor
                .putBoolean(PREFIX_AUTO_PAUSED + moduleId, state.autoPaused)
                .putInt(PREFIX_ERROR_COUNT + moduleId, state.consecutiveErrors)
            if (state.reason != null) {
                editor.putString(PREFIX_ERROR_REASON + moduleId, state.reason)
            } else {
                editor.remove(PREFIX_ERROR_REASON + moduleId)
            }
        }
        editor.apply()
    }

    @Synchronized
    fun clearRuntimeState(moduleId: String) {
        if (!ModuleLimits.isValidModuleId(moduleId)) return
        runtimePrefs.edit()
            .remove(PREFIX_AUTO_PAUSED + moduleId)
            .remove(PREFIX_ERROR_COUNT + moduleId)
            .remove(PREFIX_ERROR_REASON + moduleId)
            .apply()
    }

    @Synchronized
    fun removeModuleCompletely(moduleId: String) {
        clearOverride(moduleId)
        clearRuntimeState(moduleId)
    }

    fun getRevision(): Long = try {
        runtimePrefs.getLong(PREF_REVISION, 0L)
    } catch (_: Exception) {
        0L
    }

    @Synchronized
    fun bumpRevision(): Long {
        val next = getRevision() + 1L
        runtimePrefs.edit().putLong(PREF_REVISION, next).apply()
        return next
    }

    fun registerRuntimeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        runtimePrefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterRuntimeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        runtimePrefs.unregisterOnSharedPreferenceChangeListener(listener)
    }
}
