package com.anonymousx97.ophis.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class TaskScheduleTest {

    @Test
    fun intervalAndOneShotComputeNextRun() {
        val now = 1_700_000_000_000L
        assertEquals(now + 60_000L, TaskSchedule.initialNextRunAtMs(TaskSchedule.KIND_EVERY, "60", now))
        // Clamped to minimum 5s
        assertEquals(now + 5_000L, TaskSchedule.initialNextRunAtMs(TaskSchedule.KIND_EVERY, "1", now))
        assertEquals(now + 10_000L, TaskSchedule.initialNextRunAtMs(TaskSchedule.KIND_AFTER, "10", now))
        assertNull(TaskSchedule.nextAfterFireMs(TaskSchedule.KIND_AFTER, "10", now))
        assertNull(TaskSchedule.initialNextRunAtMs(TaskSchedule.KIND_AT, "100", now))
        assertEquals(now + 5_000L, TaskSchedule.initialNextRunAtMs(TaskSchedule.KIND_AT, ((now + 5_000L) / 1000.0).toString(), now))
    }

    @Test
    fun cronComputesNextMatchingMinute() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.JANUARY, 1, 8, 50, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val next = TaskSchedule.nextCronMs("0 9 * * *", cal.timeInMillis)
        assertNotNull(next)
        val got = Calendar.getInstance().apply { timeInMillis = next!! }
        assertEquals(9, got.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, got.get(Calendar.MINUTE))
        assertEquals(1, got.get(Calendar.DAY_OF_MONTH))
        assertTrue(next!! > cal.timeInMillis)
    }

    @Test
    fun invalidCronReturnsNull() {
        assertNull(TaskSchedule.nextCronMs("bad expr", 1_700_000_000_000L))
        assertNull(TaskSchedule.nextCronMs("99 * * * *", 1_700_000_000_000L))
        assertNull(TaskSchedule.nextCronMs("0 0 31 2 *", 1_700_000_000_000L))
    }
}
