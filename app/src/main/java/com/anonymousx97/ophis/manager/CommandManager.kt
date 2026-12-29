package com.anonymousx97.ophis.manager

import android.content.Context
import android.content.SharedPreferences
import com.anonymousx97.ophis.module.ModuleLimits
import org.json.JSONArray

/**
 * Manages global trigger prefixes and the optional closing trigger, with lock-free
 * `@Volatile` snapshots for [com.anonymousx97.ophis.service.AssistantService] hot paths.
 */
class CommandManager(context: Context) {
    private val settingsPrefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(SecurityGuard.PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var cachedPrefixValue: String = DEFAULT_PREFIX

    @Volatile
    private var cachedClosingTriggerValue: String = DEFAULT_CLOSING_TRIGGER

    fun peekTriggerPrefix(): String = cachedPrefixValue

    fun peekClosingTrigger(): String = cachedClosingTriggerValue

    /** Refreshes the in-memory prefix caches; call off the main thread. */
    fun warmCache() {
        val prefixes = getTriggerPrefixes()
        cachedPrefixValue = prefixes.firstOrNull() ?: DEFAULT_PREFIX
        cachedPrefixesList = prefixes
        cachedClosingTriggerValue = getClosingTrigger()
    }

    companion object {
        const val DEFAULT_PREFIX = "."
        const val DEFAULT_CLOSING_TRIGGER = "$"
        const val PREF_TRIGGER_PREFIX = "trigger_prefix"
        const val PREF_TRIGGER_PREFIXES = "trigger_prefixes"
        const val PREF_CLOSING_TRIGGER = "closing_trigger"

        @Volatile
        private var cachedPrefixesList: List<String> = listOf(DEFAULT_PREFIX)

        /** Lock-free process-wide snapshot of active trigger prefixes for prompt formatting. */
        fun peekCachedPrefixes(): List<String> = cachedPrefixesList

        /** Parses a whitespace/comma-separated list of global trigger prefixes. */
        fun parseTriggerPrefixes(raw: String): List<String> =
            raw.trim()
                .split(Regex("[\\s,]+"))
                .filter { it.isNotEmpty() }
                .distinct()
    }

    fun getTriggerPrefix(): String {
        val value = try {
            settingsPrefs.getString(PREF_TRIGGER_PREFIX, DEFAULT_PREFIX) ?: DEFAULT_PREFIX
        } catch (_: Exception) {
            DEFAULT_PREFIX
        }
        cachedPrefixValue = value
        return value
    }

    fun getTriggerPrefixes(): List<String> {
        return try {
            val raw = settingsPrefs.getString(PREF_TRIGGER_PREFIXES, null)
            if (!raw.isNullOrBlank()) {
                val arr = JSONArray(raw)
                val out = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i, "").trim()
                    if (ModuleLimits.isValidTriggerPrefix(p) && p !in out) {
                        out.add(p)
                    }
                }
                if (out.isNotEmpty()) {
                    cachedPrefixesList = out
                    return out
                }
            }
            listOf(getTriggerPrefix()).also { cachedPrefixesList = it }
        } catch (_: Exception) {
            listOf(getTriggerPrefix()).also { cachedPrefixesList = it }
        }
    }

    @Synchronized
    fun setTriggerPrefixes(newPrefixes: List<String>): Boolean {
        val cleaned = newPrefixes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleaned.isEmpty() || cleaned.any { !ModuleLimits.isValidTriggerPrefix(it) }) return false
        val primary = cleaned.first()
        val arrJson = JSONArray().apply { cleaned.forEach { put(it) } }.toString()
        settingsPrefs.edit()
            .putString(PREF_TRIGGER_PREFIXES, arrJson)
            .putString(PREF_TRIGGER_PREFIX, primary)
            .apply()
        cachedPrefixValue = primary
        cachedPrefixesList = cleaned
        return true
    }

    @Synchronized
    fun setTriggerPrefix(newPrefix: String): Boolean {
        if (newPrefix.length != 1 || newPrefix[0].isLetterOrDigit() || newPrefix[0].isWhitespace()) return false
        return setTriggerPrefixes(listOf(newPrefix))
    }

    fun getClosingTrigger(): String {
        val value = try {
            settingsPrefs.getString(PREF_CLOSING_TRIGGER, DEFAULT_CLOSING_TRIGGER) ?: DEFAULT_CLOSING_TRIGGER
        } catch (_: Exception) {
            DEFAULT_CLOSING_TRIGGER
        }
        val valid = if (ModuleLimits.isValidTriggerPrefix(value)) value else DEFAULT_CLOSING_TRIGGER
        cachedClosingTriggerValue = valid
        return valid
    }

    @Synchronized
    fun setClosingTrigger(newClosing: String): Boolean {
        val trimmed = newClosing.trim()
        if (!ModuleLimits.isValidTriggerPrefix(trimmed)) return false
        settingsPrefs.edit().putString(PREF_CLOSING_TRIGGER, trimmed).apply()
        cachedClosingTriggerValue = trimmed
        return true
    }
}
