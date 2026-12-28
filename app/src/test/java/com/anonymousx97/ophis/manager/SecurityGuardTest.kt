package com.anonymousx97.ophis.manager

import android.app.Application
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SecurityGuardTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var guard: SecurityGuard
    private lateinit var ownPackage: String

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        ownPackage = context.packageName
        prefs = context.getSharedPreferences(SecurityGuard.PREFS_NAME, 0)
        prefs.edit().clear().commit()
        guard = SecurityGuard(context)
    }

    @Test
    fun defaultsToUnpausedWithEmptyAllowlistThatBlocksEverything() {
        assertFalse(guard.isPaused())
        assertTrue(guard.getAllowedApps().isEmpty())
        assertFalse(guard.isAllowed("com.whatsapp"))
        assertFalse(guard.isAllowed("com.example.bank"))
        assertFalse(guard.isAllowed(ownPackage))
        assertFalse(guard.isAllowed(null))
        assertFalse(guard.isAllowed(""))
        assertFalse(guard.isAllowed("   "))
    }

    @Test
    fun allowlistRequiresExplicitOptInAndNeverAllowsSelfOrBlank() {
        guard.setAppAllowed("  com.whatsapp  ", true)
        guard.setAppAllowed(ownPackage, true)
        guard.setAppAllowed("   ", true)

        assertEquals(setOf("com.whatsapp"), guard.getAllowedApps())
        assertTrue(guard.isAllowed("com.whatsapp"))
        assertFalse(guard.isAllowed("com.example.bank"))
        assertFalse(guard.isAllowed(ownPackage))

        guard.setAppAllowed("com.whatsapp", false)
        assertFalse(guard.isAllowed("com.whatsapp"))
        assertTrue(guard.getAllowedApps().isEmpty())
    }

    @Test
    fun setAllowedAppsSanitizesAndReplacesExistingSet() {
        guard.setAppAllowed("com.old.app", true)
        guard.setAllowedApps(setOf(" com.whatsapp ", "", "  ", ownPackage, "org.telegram.messenger"))

        assertEquals(setOf("com.whatsapp", "org.telegram.messenger"), guard.getAllowedApps())
        assertFalse(guard.isAllowed("com.old.app"))
        assertTrue(guard.isAllowed("com.whatsapp"))
        assertTrue(guard.isAllowed("org.telegram.messenger"))
        assertFalse(guard.isAllowed(ownPackage))
    }

    @Test
    fun globalPauseBlocksAllowlistedAppsAndResumesCleanly() {
        guard.setAppAllowed("com.whatsapp", true)
        assertTrue(guard.isAllowed("com.whatsapp"))

        assertTrue(guard.togglePaused())
        assertTrue(guard.isPaused())
        assertFalse(guard.isAllowed("com.whatsapp"))

        assertFalse(guard.togglePaused())
        assertFalse(guard.isPaused())
        assertTrue(guard.isAllowed("com.whatsapp"))
        assertFalse(guard.isAllowed("com.example.bank"))
    }

    @Test
    fun corruptedPreferencesFailClosed() {
        prefs.edit()
            .putString(SecurityGuard.PREF_GLOBAL_PAUSED, "not-a-boolean")
            .putString(SecurityGuard.PREF_ALLOWED_APPS, "not-a-set")
            .commit()

        assertTrue(guard.isPaused())
        assertTrue(guard.getAllowedApps().isEmpty())
        assertFalse(guard.isAllowed("com.whatsapp"))
    }

    @Test
    fun listenerReceivesChangesAndStopsAfterUnregister() {
        val seenKeys = mutableListOf<String?>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            seenKeys.add(key)
        }
        guard.registerListener(listener)
        guard.setPaused(true)
        guard.setAppAllowed("com.whatsapp", true)
        assertEquals(
            listOf(SecurityGuard.PREF_GLOBAL_PAUSED, SecurityGuard.PREF_ALLOWED_APPS),
            seenKeys
        )

        seenKeys.clear()
        guard.unregisterListener(listener)
        guard.setPaused(false)
        assertTrue(seenKeys.isEmpty())
    }

    @Test
    fun builtInEnableGlobalAndPerBuiltInAppsOverrideBehavior() {
        assertFalse(guard.isBuiltInAllowed("ping", "com.whatsapp"))
        assertFalse(guard.canHandleTextEvent("com.whatsapp"))

        guard.setAppAllowed("com.whatsapp", true)
        guard.setAppAllowed("com.example.notes", true)
        assertTrue(guard.isBuiltInEnabled("ping"))
        assertTrue(guard.isBuiltInFollowAllowlist("ping"))
        assertTrue(guard.isBuiltInAllowed("ping", "com.whatsapp"))
        assertTrue(guard.isBuiltInAllowed("dump", "com.example.notes"))

        // Disabling a single built-in blocks only that built-in.
        guard.setBuiltInEnabled("ping", false)
        assertFalse(guard.isBuiltInEnabled("ping"))
        assertFalse(guard.isBuiltInAllowed("ping", "com.whatsapp"))
        assertTrue(guard.isBuiltInAllowed("dump", "com.whatsapp"))

        // Per-built-in Global bypass runs in any app (even outside Settings allowlist)
        // while still obeying Global Pause and the built-in ON/OFF switch.
        guard.setBuiltInGlobal("ping", true)
        assertFalse(guard.isBuiltInAllowed("ping", "com.other.app"))
        assertFalse(guard.canHandleTextEvent("com.other.app"))

        guard.setBuiltInEnabled("ping", true)
        assertTrue(guard.isBuiltInAllowed("ping", "com.other.app"))
        assertTrue(guard.canHandleTextEvent("com.other.app"))
        assertFalse(guard.isBuiltInAllowed("dump", "com.other.app"))
        assertFalse(guard.isAllowed("com.other.app"))

        guard.setPaused(true)
        assertFalse(guard.isBuiltInAllowed("ping", "com.other.app"))
        assertFalse(guard.canHandleTextEvent("com.other.app"))
        guard.setPaused(false)
        guard.setBuiltInGlobal("ping", false)

        // Turning off "follow allowlist" on one built-in with an empty list falls back to Settings allowlist.
        guard.setBuiltInFollowAllowlist("ping", false)
        assertTrue(guard.getBuiltInApps("ping").isEmpty())
        assertTrue(guard.isBuiltInAllowed("ping", "com.whatsapp"))
        assertFalse(guard.isBuiltInAllowed("ping", "com.other.app"))

        // Per-built-in app list overrides Settings allowlist ONLY for that built-in.
        guard.setBuiltInApps("ping", setOf("com.other.app", ownPackage, " "))
        assertEquals(setOf("com.other.app"), guard.getBuiltInApps("ping"))
        assertTrue(guard.canHandleTextEvent("com.other.app"))
        assertTrue(guard.isBuiltInAllowed("ping", "com.other.app"))
        assertFalse(guard.isBuiltInAllowed("ping", "com.whatsapp"))
        assertFalse(guard.isBuiltInAllowed("ping", ownPackage))
        assertTrue(guard.isBuiltInAllowed("dump", "com.whatsapp"))
        assertFalse(guard.isBuiltInAllowed("dump", "com.other.app"))
        // Regular modules / custom commands / global allowlist remain strictly governed by Settings allowlist.
        assertFalse(guard.isAllowed("com.other.app"))
        assertTrue(guard.isAllowed("com.whatsapp"))

        guard.clearBuiltInPolicy("ping")
        assertTrue(guard.isBuiltInFollowAllowlist("ping"))
        assertTrue(guard.getBuiltInApps("ping").isEmpty())
        assertFalse(guard.isBuiltInGlobal("ping"))

        assertTrue(guard.isBuiltInPolicyKey(SecurityGuard.PREF_DISABLED_BUILTINS))
        assertTrue(guard.isBuiltInPolicyKey(SecurityGuard.PREF_GLOBAL_BUILTINS))
        assertTrue(guard.isBuiltInPolicyKey(SecurityGuard.PREFIX_BUILTIN_FOLLOW_ALLOWLIST + "ping"))
        assertTrue(guard.isBuiltInPolicyKey(SecurityGuard.PREFIX_BUILTIN_APPS + "ping"))
        assertFalse(guard.isBuiltInPolicyKey(SecurityGuard.PREF_GLOBAL_PAUSED))
    }

    @Test
    fun corruptedBuiltInPreferencesFailClosed() {
        guard.setAppAllowed("com.whatsapp", true)
        prefs.edit()
            .putString(SecurityGuard.PREF_DISABLED_BUILTINS, "not-a-set")
            .putString(SecurityGuard.PREF_GLOBAL_BUILTINS, "not-a-set")
            .putString(SecurityGuard.PREFIX_BUILTIN_FOLLOW_ALLOWLIST + "ping", "not-a-boolean")
            .putString(SecurityGuard.PREFIX_BUILTIN_APPS + "ping", "not-a-set")
            .commit()

        assertFalse(guard.isBuiltInEnabled("ping"))
        assertFalse(guard.isBuiltInGlobal("ping"))
        assertTrue(guard.isBuiltInFollowAllowlist("ping"))
        assertTrue(guard.getBuiltInApps("ping").isEmpty())
        assertFalse(guard.isBuiltInAllowed("ping", "com.whatsapp"))
        assertFalse(guard.canHandleTextEvent("com.other.app"))
    }
}
