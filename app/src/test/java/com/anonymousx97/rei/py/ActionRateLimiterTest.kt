package com.anonymousx97.rei.py

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionRateLimiterTest {

    @Test
    fun enforcesPerModuleCapAndRecoversAfterWindow() {
        var now = 1_000L
        val limiter = ActionRateLimiter(maxActions = 3, windowMs = 60_000L, clockMs = { now })

        assertTrue(limiter.allow("alpha"))
        assertTrue(limiter.allow("alpha"))
        assertTrue(limiter.allow("alpha"))
        assertFalse(limiter.allow("alpha"))

        // Separate module has its own independent bucket.
        assertTrue(limiter.allow("beta"))

        // Advancing past the window frees slots.
        now = 61_001L
        assertTrue(limiter.allow("alpha"))
    }
}
