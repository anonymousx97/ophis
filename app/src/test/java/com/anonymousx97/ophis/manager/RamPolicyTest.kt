package com.anonymousx97.ophis.manager

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RamPolicyTest {

    @Test
    fun clampsMaxRamAndThresholdSafelyAgainstMemoryClass() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val prefs = ctx.getSharedPreferences("ram_policy_test", 0)
        prefs.edit().clear().commit()

        val policy = RamPolicy(prefs, memoryClassMb = 128)
        assertEquals(64, policy.safeCeilingMb)
        assertEquals(48, policy.getMaxRamMb())
        assertEquals(5, policy.getLargeThresholdMb())
        assertFalse(policy.isClearOnLockEnabled())

        policy.setMaxRamMb(500)
        assertEquals(64, policy.getMaxRamMb())
        policy.setMaxRamMb(2)
        assertEquals(RamPolicy.MIN_MAX_RAM_MB, policy.getMaxRamMb())

        policy.setLargeThresholdMb(99)
        assertEquals(RamPolicy.MIN_MAX_RAM_MB, policy.getLargeThresholdMb())
        assertFalse(policy.isLargePayload(8L * RamPolicy.BYTES_PER_MB))
        assertTrue(policy.isLargePayload(8L * RamPolicy.BYTES_PER_MB + 1L))

        policy.setClearOnLockEnabled(true)
        assertTrue(policy.isClearOnLockEnabled())
    }
}
