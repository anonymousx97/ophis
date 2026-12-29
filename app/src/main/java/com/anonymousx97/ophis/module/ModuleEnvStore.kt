package com.anonymousx97.ophis.module

import android.content.Context
import android.content.SharedPreferences
import com.anonymousx97.ophis.manager.AndroidKeystoreCipher
import com.anonymousx97.ophis.manager.KeyCipher
import org.json.JSONObject

/**
 * Per-module / per-task encrypted environment store (`module_env.xml`, backup-excluded).
 *
 * Security invariants:
 * - Values are encrypted with [KeyCipher] (Android Keystore AES-256-GCM) and never logged.
 * - Fails closed when the keystore cipher is unavailable.
 * - Strictly scoped by `moduleId` (plugin ID or task ID) — Python gets read-only access
 *   (`envGet` / `envKeys`) while writes/deletes happen only from the app UI.
 */
class ModuleEnvStore internal constructor(
    private val prefs: SharedPreferences,
    private val cipher: KeyCipher
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        AndroidKeystoreCipher()
    )

    companion object {
        const val PREFS_NAME = "module_env"
        const val MAX_KEYS_PER_MODULE = ModuleLimits.MAX_ENV_KEYS
        const val MAX_VALUE_CHARS = 4_096
        private const val KEY_PREFIX = "env:"
    }

    @Synchronized
    fun get(moduleId: String, key: String): String? {
        if (!cipher.available) return null
        if (!ModuleLimits.isValidModuleId(moduleId) || !ModuleLimits.isValidEnvKey(key)) return null
        val blob = readMap(moduleId).optString(key, "").takeIf { it.isNotEmpty() } ?: return null
        return try {
            cipher.decrypt(blob)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun listKeys(moduleId: String): List<String> {
        if (!ModuleLimits.isValidModuleId(moduleId)) return emptyList()
        val obj = readMap(moduleId)
        val out = ArrayList<String>()
        val iter = obj.keys()
        while (iter.hasNext()) {
            val k = iter.next()
            if (ModuleLimits.isValidEnvKey(k)) out.add(k)
        }
        out.sort()
        return out
    }

    @Synchronized
    fun has(moduleId: String, key: String): Boolean {
        if (!ModuleLimits.isValidModuleId(moduleId) || !ModuleLimits.isValidEnvKey(key)) return false
        return readMap(moduleId).has(key)
    }

    @Synchronized
    fun set(moduleId: String, key: String, value: String): Boolean {
        if (!cipher.available) return false
        if (!ModuleLimits.isValidModuleId(moduleId) || !ModuleLimits.isValidEnvKey(key)) return false
        if (value.length > MAX_VALUE_CHARS) return false
        val obj = readMap(moduleId)
        if (!obj.has(key) && obj.length() >= MAX_KEYS_PER_MODULE) return false
        val encrypted = try {
            cipher.encrypt(value)
        } catch (_: Exception) {
            return false
        }
        obj.put(key, encrypted)
        prefs.edit().putString(KEY_PREFIX + moduleId, obj.toString()).apply()
        return true
    }

    @Synchronized
    fun delete(moduleId: String, key: String): Boolean {
        if (!ModuleLimits.isValidModuleId(moduleId) || !ModuleLimits.isValidEnvKey(key)) return false
        val obj = readMap(moduleId)
        if (!obj.has(key)) return false
        obj.remove(key)
        val prefKey = KEY_PREFIX + moduleId
        if (obj.length() == 0) {
            prefs.edit().remove(prefKey).apply()
        } else {
            prefs.edit().putString(prefKey, obj.toString()).apply()
        }
        return true
    }

    @Synchronized
    fun clearModule(moduleId: String) {
        if (!ModuleLimits.isValidModuleId(moduleId)) return
        prefs.edit().remove(KEY_PREFIX + moduleId).apply()
    }

    @Synchronized
    fun listAllModuleIds(): List<String> {
        val all = try {
            prefs.all
        } catch (_: Exception) {
            return emptyList()
        }
        return all.keys
            .filter { it.startsWith(KEY_PREFIX) }
            .map { it.removePrefix(KEY_PREFIX) }
            .filter { ModuleLimits.isValidModuleId(it) }
            .sorted()
    }

    private fun readMap(moduleId: String): JSONObject {
        val raw = try {
            prefs.getString(KEY_PREFIX + moduleId, null)
        } catch (_: Exception) {
            return JSONObject()
        } ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }
}
