package com.anonymousx97.ophis.task

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.LogBuffer

/**
 * Non-exported receiver for Kotlin-managed Python task alarms, boot/update events, and time changes.
 *
 * Keeps `onReceive()` strictly non-blocking: all `TaskStore`, `AlarmManager`, cron math, and Python
 * work runs off the main thread with a hard safety timeout on `goAsync()` to prevent Broadcast ANRs.
 */
class TaskAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        val action = intent?.action ?: return
        val app = ctx.applicationContext as? OphisApp ?: return

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                val eventToDispatch = when (action) {
                    Intent.ACTION_BOOT_COMPLETED -> "boot"
                    Intent.ACTION_MY_PACKAGE_REPLACED -> "app_updated"
                    else -> null
                }
                app.submitReceiverWork(goAsync(), executor = app.backendExecutor) {
                    try {
                        app.taskScheduler.rescheduleAll()
                        if (eventToDispatch != null) {
                            app.taskScheduler.dispatchEvent(eventToDispatch)
                        }
                    } catch (e: Exception) {
                        LogBuffer.log("Task", "receiver error action=$action (${e.javaClass.simpleName})")
                    }
                }
            }

            TaskScheduler.ACTION_TASK_FIRE -> {
                val jobId = intent.getStringExtra(TaskScheduler.EXTRA_JOB_ID)
                    ?.takeIf { it.isNotBlank() } ?: return
                val finishOnce = app.createGuardedFinish(goAsync())
                val submitted = app.taskScheduler.submitAlarmJob(jobId, onComplete = finishOnce)
                if (!submitted) {
                    finishOnce()
                }
            }
        }
    }
}
