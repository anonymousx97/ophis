package com.anonymousx97.ophis.manager

import android.content.Context
import android.content.SharedPreferences

/**
 * Single host-side security guard enforcing Global Pause and explicit App Allowlist.
 *
 * All reads are guarded against corrupted preferences and fail closed (paused = true,
 * allowed apps = empty). The allowlist defaults to empty so nothing runs until the user
 * explicitly opts apps in.
 */
class SecurityGuard(
    private val prefs: SharedPreferences,
    internal val ownPackageName: String
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        context.applicationContext.packageName
    )

    // @Volatile snapshots keep Accessibility hot paths and UI status chips free of
    // SharedPreferences locks and eliminate prefs.all scans on every text event.
    @Volatile private var cachedGlobalPaused: Boolean = true
    @Volatile private var cachedCommandsPaused: Boolean = false
    @Volatile private var cachedTasksPaused: Boolean = false
    @Volatile private var cachedDeferredNotifications: Boolean = true
    @Volatile private var cachedAllowedApps: Set<String> = emptySet()
    @Volatile private var cachedDisabledBuiltIns: Set<String> = emptySet()
    @Volatile private var cachedGlobalBuiltIns: Set<String> = emptySet()
    @Volatile private var cachedBuiltInFollowMap: Map<String, Boolean> = emptyMap()
    @Volatile private var cachedBuiltInAppsMap: Map<String, Set<String>> = emptyMap()
    @Volatile private var cachedBuiltInsCorrupted: Boolean = false
    @Volatile private var cacheLoaded: Boolean = false

    // Strong field reference: SharedPreferences stores listeners in a WeakHashMap.
    private val cacheListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null ||
            key == PREF_GLOBAL_PAUSED ||
            key == PREF_COMMANDS_PAUSED ||
            key == PREF_TASKS_PAUSED ||
            key == PREF_DEFERRED_NOTIFICATIONS ||
            key == PREF_ALLOWED_APPS ||
            isBuiltInPolicyKey(key)
        ) {
            refreshCache()
        }
    }

    init {
        refreshCache()
        try {
            prefs.registerOnSharedPreferenceChangeListener(cacheListener)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun refreshCache() {
        cachedGlobalPaused = try { prefs.getBoolean(PREF_GLOBAL_PAUSED, false) } catch (_: Exception) { true }
        cachedCommandsPaused = try { prefs.getBoolean(PREF_COMMANDS_PAUSED, false) } catch (_: Exception) { false }
        cachedTasksPaused = try { prefs.getBoolean(PREF_TASKS_PAUSED, false) } catch (_: Exception) { false }
        cachedDeferredNotifications = try { prefs.getBoolean(PREF_DEFERRED_NOTIFICATIONS, true) } catch (_: Exception) { true }
        cachedAllowedApps = try {
            prefs.getStringSet(PREF_ALLOWED_APPS, emptySet())
                ?.asSequence()?.filter { it.isNotBlank() && it != ownPackageName }?.toSet() ?: emptySet()
        } catch (_: Exception) { emptySet() }
        var disabledCorrupted = false
        cachedDisabledBuiltIns = try {
            prefs.getStringSet(PREF_DISABLED_BUILTINS, emptySet())
                ?.asSequence()?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
        } catch (_: Exception) {
            disabledCorrupted = true
            emptySet()
        }
        cachedBuiltInsCorrupted = disabledCorrupted
        cachedGlobalBuiltIns = try {
            prefs.getStringSet(PREF_GLOBAL_BUILTINS, emptySet())
                ?.asSequence()?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
        } catch (_: Exception) { emptySet() }
        val followMap = HashMap<String, Boolean>()
        val appsMap = HashMap<String, Set<String>>()
        try {
            for ((k, v) in prefs.all) {
                when {
                    k.startsWith(PREFIX_BUILTIN_FOLLOW_ALLOWLIST) -> {
                        val id = k.removePrefix(PREFIX_BUILTIN_FOLLOW_ALLOWLIST)
                        if (id.isNotEmpty() && v is Boolean) followMap[id] = v
                    }
                    k.startsWith(PREFIX_BUILTIN_APPS) -> {
                        val id = k.removePrefix(PREFIX_BUILTIN_APPS)
                        val set = (v as? Set<*>)
                            ?.asSequence()
                            ?.filterIsInstance<String>()
                            ?.filter { it.isNotBlank() && it != ownPackageName }
                            ?.toSet()
                        if (id.isNotEmpty() && set != null) appsMap[id] = set
                    }
                }
            }
        } catch (_: Exception) {
        }
        cachedBuiltInFollowMap = followMap
        cachedBuiltInAppsMap = appsMap
        cacheLoaded = true
    }

    companion object {
        const val PREFS_NAME = "settings"
        const val PREF_GLOBAL_PAUSED = "global_paused"
        const val PREF_COMMANDS_PAUSED = "commands_paused"
        const val PREF_TASKS_PAUSED = "tasks_paused"
        const val PREF_ALLOWED_APPS = "allowed_apps"
        const val PREF_DISABLED_BUILTINS = "disabled_builtins"
        const val PREF_GLOBAL_BUILTINS = "global_builtins"
        const val PREFIX_BUILTIN_FOLLOW_ALLOWLIST = "builtin_follow_allowlist:"
        const val PREFIX_BUILTIN_APPS = "builtin_apps:"
        const val PREF_DEFERRED_NOTIFICATIONS = "deferred_notifications_enabled"
    }

    fun isDeferredNotificationsEnabled(): Boolean = cachedDeferredNotifications

    @Synchronized
    fun setDeferredNotificationsEnabled(enabled: Boolean) {
        cachedDeferredNotifications = enabled
        prefs.edit().putBoolean(PREF_DEFERRED_NOTIFICATIONS, enabled).apply()
    }

    fun isPaused(): Boolean = cachedGlobalPaused

    @Synchronized
    fun setPaused(paused: Boolean) {
        cachedGlobalPaused = paused
        prefs.edit().putBoolean(PREF_GLOBAL_PAUSED, paused).apply()
    }

    @Synchronized
    fun togglePaused(): Boolean {
        val next = !cachedGlobalPaused
        setPaused(next)
        return next
    }

    fun isCommandsPaused(): Boolean = cachedCommandsPaused

    @Synchronized
    fun setCommandsPaused(paused: Boolean) {
        cachedCommandsPaused = paused
        prefs.edit().putBoolean(PREF_COMMANDS_PAUSED, paused).apply()
    }

    fun isTasksPaused(): Boolean = cachedTasksPaused

    @Synchronized
    fun setTasksPaused(paused: Boolean) {
        cachedTasksPaused = paused
        prefs.edit().putBoolean(PREF_TASKS_PAUSED, paused).apply()
    }

    fun isCommandsBlocked(): Boolean = cachedGlobalPaused || cachedCommandsPaused

    fun isTasksBlocked(): Boolean = cachedGlobalPaused || cachedTasksPaused

    fun getAllowedApps(): Set<String> = cachedAllowedApps

    @Synchronized
    fun setAllowedApps(packages: Set<String>) {
        val cleaned = packages.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && it != ownPackageName }
            .toSet()
        cachedAllowedApps = cleaned
        prefs.edit().putStringSet(PREF_ALLOWED_APPS, HashSet(cleaned)).apply()
    }

    @Synchronized
    fun setAppAllowed(packageName: String, allowed: Boolean) {
        val trimmed = packageName.trim()
        if (trimmed.isEmpty() || trimmed == ownPackageName) return
        val updated = cachedAllowedApps.toMutableSet()
        if (allowed) {
            updated.add(trimmed)
        } else {
            updated.remove(trimmed)
        }
        val snapshot = updated.toSet()
        cachedAllowedApps = snapshot
        prefs.edit().putStringSet(PREF_ALLOWED_APPS, HashSet(snapshot)).apply()
    }

    /**
     * Fails closed when globally paused, when [targetPackage] is null/blank/this app,
     * or when [targetPackage] is not explicitly present in the allowlist.
     */
    fun isAllowed(targetPackage: CharSequence?): Boolean {
        if (cachedGlobalPaused) return false
        val pkg = targetPackage?.toString()?.takeIf { it.isNotBlank() } ?: return false
        if (pkg == ownPackageName) return false
        return pkg in cachedAllowedApps
    }

    fun getDisabledBuiltIns(): Set<String> = cachedDisabledBuiltIns

    fun isBuiltInEnabled(builtInId: String): Boolean {
        val id = builtInId.trim()
        if (id.isEmpty() || !cacheLoaded || cachedBuiltInsCorrupted) return false
        return id !in cachedDisabledBuiltIns
    }

    @Synchronized
    fun setBuiltInEnabled(builtInId: String, enabled: Boolean) {
        val id = builtInId.trim()
        if (id.isEmpty()) return
        val updated = cachedDisabledBuiltIns.toMutableSet()
        if (enabled) updated.remove(id) else updated.add(id)
        val snapshot = updated.toSet()
        cachedDisabledBuiltIns = snapshot
        prefs.edit().putStringSet(PREF_DISABLED_BUILTINS, HashSet(snapshot)).apply()
    }

    fun getGlobalBuiltIns(): Set<String> = cachedGlobalBuiltIns

    fun isBuiltInGlobal(builtInId: String): Boolean {
        val id = builtInId.trim()
        if (id.isEmpty()) return false
        return id in cachedGlobalBuiltIns
    }

    @Synchronized
    fun setBuiltInGlobal(builtInId: String, global: Boolean) {
        val id = builtInId.trim()
        if (id.isEmpty()) return
        val updated = cachedGlobalBuiltIns.toMutableSet()
        if (global) updated.add(id) else updated.remove(id)
        val snapshot = updated.toSet()
        cachedGlobalBuiltIns = snapshot
        prefs.edit().putStringSet(PREF_GLOBAL_BUILTINS, HashSet(snapshot)).apply()
    }

    fun isBuiltInFollowAllowlist(builtInId: String): Boolean {
        val id = builtInId.trim()
        if (id.isEmpty()) return true
        return cachedBuiltInFollowMap[id] ?: true
    }

    @Synchronized
    fun setBuiltInFollowAllowlist(builtInId: String, followAllowlist: Boolean) {
        val id = builtInId.trim()
        if (id.isEmpty()) return
        val updated = HashMap(cachedBuiltInFollowMap).apply { put(id, followAllowlist) }
        cachedBuiltInFollowMap = updated
        prefs.edit().putBoolean(PREFIX_BUILTIN_FOLLOW_ALLOWLIST + id, followAllowlist).apply()
    }

    fun getBuiltInApps(builtInId: String): Set<String> {
        val id = builtInId.trim()
        if (id.isEmpty()) return emptySet()
        return cachedBuiltInAppsMap[id].orEmpty()
    }

    @Synchronized
    fun setBuiltInApps(builtInId: String, packages: Set<String>) {
        val id = builtInId.trim()
        if (id.isEmpty()) return
        val cleaned = packages.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && it != ownPackageName }
            .toSet()
        val updated = HashMap(cachedBuiltInAppsMap).apply { put(id, cleaned) }
        cachedBuiltInAppsMap = updated
        prefs.edit().putStringSet(PREFIX_BUILTIN_APPS + id, HashSet(cleaned)).apply()
    }

    @Synchronized
    fun setBuiltInAppAllowed(builtInId: String, packageName: String, allowed: Boolean) {
        val id = builtInId.trim()
        val pkg = packageName.trim()
        if (id.isEmpty() || pkg.isEmpty() || pkg == ownPackageName) return
        val updatedSet = getBuiltInApps(id).toMutableSet()
        if (allowed) updatedSet.add(pkg) else updatedSet.remove(pkg)
        setBuiltInApps(id, updatedSet)
    }

    @Synchronized
    fun clearBuiltInPolicy(builtInId: String) {
        val id = builtInId.trim()
        if (id.isEmpty()) return
        val globals = cachedGlobalBuiltIns.toMutableSet().apply { remove(id) }.toSet()
        val disabled = cachedDisabledBuiltIns.toMutableSet().apply { remove(id) }.toSet()
        val followMap = HashMap(cachedBuiltInFollowMap).apply { remove(id) }
        val appsMap = HashMap(cachedBuiltInAppsMap).apply { remove(id) }
        cachedGlobalBuiltIns = globals
        cachedDisabledBuiltIns = disabled
        cachedBuiltInFollowMap = followMap
        cachedBuiltInAppsMap = appsMap
        prefs.edit()
            .putStringSet(PREF_GLOBAL_BUILTINS, HashSet(globals))
            .putStringSet(PREF_DISABLED_BUILTINS, HashSet(disabled))
            .remove(PREFIX_BUILTIN_FOLLOW_ALLOWLIST + id)
            .remove(PREFIX_BUILTIN_APPS + id)
            .apply()
    }

    /**
     * Lock-free hot-path check reading strictly from @Volatile snapshots (never touches prefs.all).
     */
    fun canHandleTextEvent(targetPackage: CharSequence?): Boolean {
        if (cachedGlobalPaused) return false
        val pkg = targetPackage?.toString()?.takeIf { it.isNotBlank() } ?: return false
        if (pkg == ownPackageName) return false
        if (pkg in cachedAllowedApps) return true
        if (cachedBuiltInsCorrupted) return false
        val disabled = cachedDisabledBuiltIns
        if (cachedGlobalBuiltIns.any { it !in disabled }) return true
        val followMap = cachedBuiltInFollowMap
        for ((id, apps) in cachedBuiltInAppsMap) {
            if (id in disabled) continue
            if (followMap[id] ?: true) continue
            if (pkg in apps) return true
        }
        return false
    }

    /**
     * Evaluates a built-in module in [targetPackage]:
     * 1. Global Pause, blank/self package, and built-in ON/OFF toggle always apply.
     * 2. If the built-in's `Global` bypass is enabled, it works in any app.
     * 3. If the built-in dishonors `Settings → App Allowlist` and has apps selected,
     *    its independent app list overrides the global allowlist.
     * 4. Otherwise, `Settings → App Allowlist` is honored.
     */
    fun isBuiltInAllowed(builtInId: String, targetPackage: CharSequence?): Boolean {
        if (isPaused()) return false
        val pkg = targetPackage?.toString()?.takeIf { it.isNotBlank() } ?: return false
        if (pkg == ownPackageName) return false
        if (!isBuiltInEnabled(builtInId)) return false
        if (isBuiltInGlobal(builtInId)) return true
        if (!isBuiltInFollowAllowlist(builtInId)) {
            val builtInApps = getBuiltInApps(builtInId)
            if (builtInApps.isNotEmpty()) {
                return pkg in builtInApps
            }
        }
        return pkg in getAllowedApps()
    }

    fun isBuiltInPolicyKey(key: String?): Boolean =
        key != null && (
            key == PREF_DISABLED_BUILTINS ||
                key == PREF_GLOBAL_BUILTINS ||
                key.startsWith(PREFIX_BUILTIN_FOLLOW_ALLOWLIST) ||
                key.startsWith(PREFIX_BUILTIN_APPS)
            )

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }
}
