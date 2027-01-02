package com.anonymousx97.rei.task

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TaskConditionEvaluatorTest {

    private val healthy = DeviceConditionSnapshot(
        isCharging = true,
        isUnmeteredNetwork = true,
        batteryPercent = 80,
        minuteOfDay = 12 * 60
    )

    @Test
    fun `empty conditions always allow`() {
        assertNull(
            TaskConditionEvaluator.evaluate(
                TaskConditions.NONE,
                DeviceConditionSnapshot(false, false, 5, 23 * 60)
            )
        )
    }

    @Test
    fun `requireCharging skips when discharging`() {
        val cond = TaskConditions(requireCharging = true)
        assertNull(TaskConditionEvaluator.evaluate(cond, healthy))
        assertEquals("not_charging", TaskConditionEvaluator.evaluate(cond, healthy.copy(isCharging = false)))
    }

    @Test
    fun `requireWifi skips when metered`() {
        val cond = TaskConditions(requireWifi = true)
        assertNull(TaskConditionEvaluator.evaluate(cond, healthy))
        assertEquals("no_wifi", TaskConditionEvaluator.evaluate(cond, healthy.copy(isUnmeteredNetwork = false)))
    }

    @Test
    fun `minBattery skips below threshold and allows unknown`() {
        val cond = TaskConditions(minBattery = 30)
        assertNull(TaskConditionEvaluator.evaluate(cond, healthy.copy(batteryPercent = 30)))
        assertNull(TaskConditionEvaluator.evaluate(cond, healthy.copy(batteryPercent = -1)))
        assertEquals("battery_18<30", TaskConditionEvaluator.evaluate(cond, healthy.copy(batteryPercent = 18)))
    }

    @Test
    fun `quietHours handles daytime and midnight wrap`() {
        assertTrue(TaskConditionEvaluator.isInQuietHours(23 * 60, 22 * 60, 7 * 60))
        assertTrue(TaskConditionEvaluator.isInQuietHours(2 * 60, 22 * 60, 7 * 60))
        assertFalse(TaskConditionEvaluator.isInQuietHours(12 * 60, 22 * 60, 7 * 60))
        assertFalse(TaskConditionEvaluator.isInQuietHours(7 * 60, 22 * 60, 7 * 60))
        assertTrue(TaskConditionEvaluator.isInQuietHours(10 * 60, 9 * 60, 17 * 60))
        assertFalse(TaskConditionEvaluator.isInQuietHours(10 * 60, 10 * 60, 10 * 60))
        assertNull(TaskConditionEvaluator.parseQuietHours("25:00-07:00"))
        assertNull(TaskConditionEvaluator.parseQuietHours("bad"))

        val cond = TaskConditions(quietHours = "22:00-07:00")
        assertEquals("quiet_hours", TaskConditionEvaluator.evaluate(cond, healthy.copy(minuteOfDay = 23 * 60 + 15)))
        assertNull(TaskConditionEvaluator.evaluate(cond, healthy.copy(minuteOfDay = 12 * 60)))
    }

    @Test
    fun `conditions round trip through json`() {
        val cond = TaskConditions(
            requireCharging = true,
            requireWifi = true,
            minBattery = 25,
            quietHours = "22:30-06:30"
        )
        assertEquals(cond, TaskConditions.fromJson(JSONObject(cond.toJson().toString())))
    }
}
