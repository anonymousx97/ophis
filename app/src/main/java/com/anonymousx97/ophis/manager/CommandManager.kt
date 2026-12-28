package com.anonymousx97.ophis.manager

import android.content.Context
import android.content.SharedPreferences
import com.anonymousx97.ophis.model.Command
import com.anonymousx97.ophis.model.CommandType
import com.anonymousx97.ophis.module.ModuleLimits
import org.json.JSONArray
import org.json.JSONObject

class CommandManager(
    context: Context,
    private val securityGuard: SecurityGuard = SecurityGuard(context)
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("commands", Context.MODE_PRIVATE)
    private val settingsPrefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Volatile
    private var cachedCommands: List<Command>? = null
    @Volatile
    private var cacheTimestamp = 0L
    /**
     * Raw JSON [cachedCommands] was parsed from, so an expired TTL can be revalidated with a
     * string compare instead of re-parsing every command. The TTL has to stay: the UI and the
     * accessibility service hold separate CommandManager instances in one process, and this is
     * how the service notices commands edited in the UI.
     */
    @Volatile
    private var cachedCommandsJson: String? = null
    /**
     * Prefix [cachedCommands] was built with. Part of the cache key because built-in triggers
     * are derived from it.
     */
    @Volatile
    private var cachedPrefix: String? = null
    @Volatile
    private var cachedPrefixValue: String = DEFAULT_PREFIX
    @Volatile
    private var cachedClosingTriggerValue: String = DEFAULT_CLOSING_TRIGGER

    fun peekTriggerPrefix(): String = cachedPrefixValue

    fun peekClosingTrigger(): String = cachedClosingTriggerValue

    /** Lock-free snapshot for AccessibilityService hot paths (never reads prefs or parses JSON). */
    fun peekCommands(): List<Command> = cachedCommands ?: emptyList()

    /** Refreshes the in-memory command and prefix cache; call off the main thread. */
    fun warmCache() {
        cachedPrefixValue = getTriggerPrefix()
        cachedClosingTriggerValue = getClosingTrigger()
        getCommands()
    }

    companion object {
        const val DEFAULT_PREFIX = "."
        const val DEFAULT_CLOSING_TRIGGER = "$"
        const val PREF_TRIGGER_PREFIX = "trigger_prefix"
        const val PREF_TRIGGER_PREFIXES = "trigger_prefixes"
        const val PREF_CLOSING_TRIGGER = "closing_trigger"
        private const val CACHE_TTL_MS = 5_000L

        /** Limits enforced on every write path — see [isValidCommand] / [importCommands]. */
        const val MAX_TRIGGER_LENGTH = 50
        const val MAX_PROMPT_LENGTH = 5_000
        const val MAX_CUSTOM_COMMANDS = 100

        /** Parses a whitespace/comma-separated list of global trigger prefixes. */
        fun parseTriggerPrefixes(raw: String): List<String> =
            raw.trim()
                .split(Regex("[\\s,]+"))
                .filter { it.isNotEmpty() }
                .distinct()

        /** Whether a custom command is storable. */
        fun isValidCommand(trigger: String, prompt: String, prefix: String): Boolean =
            trigger.isNotBlank() && prompt.isNotBlank() &&
                trigger.length <= MAX_TRIGGER_LENGTH && prompt.length <= MAX_PROMPT_LENGTH &&
                trigger.startsWith(prefix) && trigger.length > prefix.length
    }

    // Built-in commands now live as editable Lua modules under `filesDir/modules/_builtins/`.
    private val systemDefinitions: List<Pair<String, String>> = emptyList()

    /** Drops the cache and its validity key so the next [getCommands] rebuilds from prefs. */
    private fun invalidateCache() {
        cachedCommands = null
        cachedCommandsJson = null
        cachedPrefix = null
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
                if (out.isNotEmpty()) return out
            }
            listOf(getTriggerPrefix())
        } catch (_: Exception) {
            listOf(getTriggerPrefix())
        }
    }

    @Synchronized fun setTriggerPrefixes(newPrefixes: List<String>): Boolean {
        val cleaned = newPrefixes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleaned.isEmpty() || cleaned.any { !ModuleLimits.isValidTriggerPrefix(it) }) return false
        val primary = cleaned.first()
        val arrJson = JSONArray().apply { cleaned.forEach { put(it) } }.toString()
        // Write prefixes first so crash between writes is self-healing on retry
        settingsPrefs.edit()
            .putString(PREF_TRIGGER_PREFIXES, arrJson)
            .putString(PREF_TRIGGER_PREFIX, primary)
            .apply()
        migrateCustomCommandsToPrefix(primary)
        invalidateCache()
        return true
    }

    @Synchronized fun setTriggerPrefix(newPrefix: String): Boolean {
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

    @Synchronized fun setClosingTrigger(newClosing: String): Boolean {
        val trimmed = newClosing.trim()
        if (!ModuleLimits.isValidTriggerPrefix(trimmed)) return false
        settingsPrefs.edit().putString(PREF_CLOSING_TRIGGER, trimmed).apply()
        cachedClosingTriggerValue = trimmed
        return true
    }

    private fun migrateCustomCommandsToPrefix(newPrefix: String) {
        val customStr = prefs.getString("custom_commands", "[]") ?: "[]"
        val arr = try { JSONArray(customStr) } catch (_: Exception) {
            prefs.edit().putString("custom_commands", "[]").apply()
            return
        }
        val newArr = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val type = obj.optString("type", CommandType.TEXT_REPLACER.name)
            if (type != CommandType.TEXT_REPLACER.name) continue
            val oldTrigger = obj.optString("trigger", "")
            val prompt = obj.optString("prompt", "")
            if (oldTrigger.isEmpty() || prompt.isEmpty()) continue
            val migrated = if (!oldTrigger.startsWith(newPrefix)) {
                val stripped = oldTrigger.dropWhile { !it.isLetterOrDigit() }
                if (stripped.isEmpty()) continue
                newPrefix + stripped
            } else oldTrigger
            val newObj = JSONObject()
            newObj.put("trigger", migrated)
            newObj.put("prompt", prompt)
            newObj.put("type", CommandType.TEXT_REPLACER.name)
            newArr.put(newObj)
        }
        prefs.edit().putString("custom_commands", newArr.toString()).apply()
    }

    private fun getBuiltInCommands(): List<Command> {
        val prefix = getTriggerPrefix()
        return systemDefinitions.map { (name, prompt) -> Command("$prefix$name", prompt, true) }
    }

    @Volatile
    private var migrating = false

    @Synchronized fun getCommands(): List<Command> {
        val now = System.currentTimeMillis()
        val cached = cachedCommands
        if (cached != null && now - cacheTimestamp < CACHE_TTL_MS) return cached
        val prefix = getTriggerPrefix()
        val customStr = prefs.getString("custom_commands", "[]") ?: "[]"
        if (cached != null && customStr == cachedCommandsJson && prefix == cachedPrefix) {
            cacheTimestamp = now
            return cached
        }
        // Guard against a corrupted store — an unhandled JSONException here would
        // crash the accessibility service on every text-change event with no recovery.
        val arr = try { JSONArray(customStr) } catch (_: Exception) {
            prefs.edit().putString("custom_commands", "[]").apply()
            JSONArray()
        }
        val customCommands = mutableListOf<Command>()
        var needsMigration = false
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val type = obj.optString("type", CommandType.TEXT_REPLACER.name)
            if (type != CommandType.TEXT_REPLACER.name) continue
            val trigger = obj.optString("trigger", "")
            val prompt = obj.optString("prompt", "")
            if (trigger.isEmpty() || prompt.isEmpty()) continue
            if (!trigger.startsWith(prefix)) needsMigration = true
            customCommands.add(Command(trigger, prompt, false, CommandType.TEXT_REPLACER))
        }
        if (needsMigration && !migrating) {
            migrating = true
            try {
                setTriggerPrefix(prefix)
                return getCommands()
            } finally {
                migrating = false
            }
        }
        val result = (getBuiltInCommands() + customCommands).sortedByDescending { it.trigger.length }
        cachedCommands = result
        cachedCommandsJson = customStr
        cachedPrefix = prefix
        cacheTimestamp = System.currentTimeMillis()
        return result
    }

    /**
     * Stores [command], replacing [replacing] in the same write.
     * Returns false if the command is not storable or max count would be exceeded.
     */
    @Synchronized fun saveCustomCommand(command: Command, replacing: String = command.trigger): Boolean {
        if (!isValidCommand(command.trigger, command.prompt, getTriggerPrefix())) return false
        val customStr = prefs.getString("custom_commands", "[]") ?: "[]"
        val arr = try { JSONArray(customStr) } catch (_: Exception) { JSONArray() }
        val newArr = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val trigger = obj.optString("trigger")
            if (trigger != replacing && trigger != command.trigger) {
                newArr.put(obj)
            }
        }
        if (newArr.length() >= MAX_CUSTOM_COMMANDS) return false
        val newObj = JSONObject()
        newObj.put("trigger", command.trigger)
        newObj.put("prompt", command.prompt)
        newObj.put("type", CommandType.TEXT_REPLACER.name)
        newArr.put(newObj)
        prefs.edit().putString("custom_commands", newArr.toString()).apply()
        invalidateCache()
        return true
    }

    @Synchronized fun removeCustomCommand(trigger: String) {
        val customStr = prefs.getString("custom_commands", "[]") ?: "[]"
        val arr = try { JSONArray(customStr) } catch (_: Exception) { JSONArray() }
        val newArr = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optString("trigger") != trigger) {
                newArr.put(obj)
            }
        }
        prefs.edit().putString("custom_commands", newArr.toString()).apply()
        invalidateCache()
    }

    @Synchronized fun exportCommands(): String {
        return prefs.getString("custom_commands", "[]") ?: "[]"
    }

    /**
     * Imports local text-replacer commands from a backup, sanitizing entries and dropping
     * legacy non-local (AI) entries so old prompts are never pasted verbatim.
     */
    @Synchronized fun importCommands(json: String): Boolean {
        return try {
            val arr = JSONArray(json)
            val prefix = getTriggerPrefix()
            val cleaned = JSONArray()
            val seenTriggers = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                if (cleaned.length() >= MAX_CUSTOM_COMMANDS) break
                val obj = arr.optJSONObject(i) ?: continue
                val type = obj.optString("type", CommandType.TEXT_REPLACER.name)
                if (type != CommandType.TEXT_REPLACER.name) continue
                var trigger = obj.optString("trigger", "").trim()
                val prompt = obj.optString("prompt", "").take(MAX_PROMPT_LENGTH)
                if (trigger.isEmpty() || prompt.isBlank()) continue
                if (!trigger.startsWith(prefix)) {
                    val stripped = if (!trigger[0].isLetterOrDigit()) trigger.substring(1) else trigger
                    trigger = prefix + stripped
                }
                trigger = trigger.take(MAX_TRIGGER_LENGTH)
                if (trigger.length <= prefix.length) continue
                if (!seenTriggers.add(trigger)) continue
                val out = JSONObject()
                out.put("trigger", trigger)
                out.put("prompt", prompt)
                out.put("type", CommandType.TEXT_REPLACER.name)
                cleaned.put(out)
            }
            if (arr.length() > 0 && cleaned.length() == 0) return false
            prefs.edit().putString("custom_commands", cleaned.toString()).apply()
            invalidateCache()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun builtInId(command: Command): String? {
        if (!command.isBuiltIn) return null
        val prefix = getTriggerPrefix()
        return if (command.trigger.startsWith(prefix) && command.trigger.length > prefix.length) {
            command.trigger.removePrefix(prefix)
        } else {
            null
        }
    }

    fun findCommand(text: String, targetPackage: String?, useCacheOnly: Boolean = false): Command? {
        val commands = if (useCacheOnly) peekCommands() else getCommands()
        val prefix = if (useCacheOnly) peekTriggerPrefix() else getTriggerPrefix()
        for (cmd in commands) {  // Already sorted by trigger length in getCommands()
            if (text.endsWith(cmd.trigger)) {
                if (cmd.isBuiltIn) {
                    if (!cmd.trigger.startsWith(prefix)) continue
                    val id = cmd.trigger.removePrefix(prefix)
                    if (!isBuiltInAllowed(id, targetPackage)) continue
                } else if (targetPackage != null && !securityGuard.isAllowed(targetPackage)) {
                    continue
                }
                return cmd
            }
        }
        return null
    }

    fun findCommand(text: String): Command? = findCommand(text, targetPackage = null)

    private fun isBuiltInAllowed(id: String, targetPackage: String?): Boolean {
        if (!securityGuard.isBuiltInEnabled(id)) return false
        if (targetPackage != null) {
            return securityGuard.isBuiltInAllowed(id, targetPackage)
        }
        return true
    }
}
