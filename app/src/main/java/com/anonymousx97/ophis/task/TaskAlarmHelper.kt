package com.anonymousx97.ophis.task

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.anonymousx97.ophis.manager.LogBuffer

/**
 * Low-level `AlarmManager` arm/cancel helper for [TaskScheduler].
 *
 * Uses `setAndAllowWhileIdle` by default (zero permission prompt on API 24-35) and upgrades to
 * `setExactAndAllowWhileIdle` only when already permitted on API 31+.
 */
internal class TaskAlarmHelper(context: Context) {
    private val appContext = context.applicationContext

    companion object {
        private const val REQUEST_CODE_BASE = 400_000
    }

    fun setAlarm(jobId: String, triggerAtMs: Long) {
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = alarmPendingIntent(jobId)
        try {
            val useExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (useExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
        } catch (_: SecurityException) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            } catch (_: Exception) {
                LogBuffer.log("Task", "alarm failed id=$jobId")
            }
        } catch (e: Exception) {
            LogBuffer.log("Task", "alarm error id=$jobId (${e.javaClass.simpleName})")
        }
    }

    fun cancelAlarm(jobId: String) {
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        try {
            am.cancel(alarmPendingIntent(jobId))
        } catch (_: Exception) {
        }
    }

    private fun alarmPendingIntent(jobId: String): PendingIntent {
        val intent = Intent(appContext, TaskAlarmReceiver::class.java).apply {
            action = TaskScheduler.ACTION_TASK_FIRE
            putExtra(TaskScheduler.EXTRA_JOB_ID, jobId)
        }
        val reqCode = REQUEST_CODE_BASE + (jobId.hashCode() and 0x0FFFFFFF)
        return PendingIntent.getBroadcast(
            appContext,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
