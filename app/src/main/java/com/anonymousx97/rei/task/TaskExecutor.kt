package com.anonymousx97.rei.task

import com.anonymousx97.rei.backgroundThreadFactory
import com.anonymousx97.rei.manager.LogBuffer
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Bounded background runner and overlap guard for [TaskScheduler].
 *
 * Caps concurrency at 2 daemon threads (`THREAD_PRIORITY_BACKGROUND`, idle timeout 30s) and
 * queue depth at 64 so wakeup bursts never spawn unbounded threads.
 */
internal class TaskExecutor(
    private val store: TaskStore,
    private val isTasksBlocked: () -> Boolean,
    private val taskRunnerProvider: () -> ((jobId: String, taskId: String, argsJson: String, kwargsJson: String) -> Pair<Boolean, String?>)?,
    private val rescheduleAfterFire: (ScheduledJob) -> ScheduledJob?,
    private val checkConditions: (ScheduledJob) -> String? = { null }
) {
    private val runningJobIds = ConcurrentHashMap.newKeySet<String>()
    private val pool = ThreadPoolExecutor(
        2,
        2,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(64),
        backgroundThreadFactory("ReiTaskExec")
    ).apply { allowCoreThreadTimeOut(true) }

    fun tryAcquireRun(job: ScheduledJob): Boolean {
        if (job.allowMultiple) return true
        return runningJobIds.add(job.id)
    }

    fun releaseRun(jobId: String) {
        runningJobIds.remove(jobId)
    }

    fun isRunning(jobId: String): Boolean = runningJobIds.contains(jobId)

    fun recordRunOutcome(jobId: String, ok: Boolean, errorSummary: String?) {
        val current = store.get(jobId) ?: return
        store.put(
            current.copy(
                lastRunAtMs = System.currentTimeMillis(),
                runCount = current.runCount + 1,
                lastError = if (ok) null else errorSummary?.take(160)
            )
        )
    }

    /** Submits alarm-triggered execution onto the bounded pool; calls [onComplete] on exit. */
    fun submitAlarmJob(jobId: String, onComplete: () -> Unit): Boolean = try {
        pool.execute {
            var acquired = false
            try {
                val job = store.get(jobId) ?: return@execute
                if (!job.enabled || job.paused) return@execute

                // Always advance/remove schedule immediately so missed ticks never burst.
                rescheduleAfterFire(job)

                if (isTasksBlocked()) {
                    LogBuffer.log("Task", "skip paused id=${job.id} task=${job.taskId}")
                    return@execute
                }
                checkConditions(job)?.let { reason ->
                    LogBuffer.log("Task", "skipped id=${job.id} task=${job.taskId} reason=$reason")
                    return@execute
                }
                if (!tryAcquireRun(job)) {
                    LogBuffer.log("Task", "skip overlap id=${job.id}")
                    return@execute
                }
                acquired = true
                val runner = taskRunnerProvider() ?: run {
                    LogBuffer.log("Task", "alarm id=${job.id} no runner attached")
                    return@execute
                }
                val (ok, err) = runner(job.id, job.taskId, job.argsJson, job.kwargsJson)
                if (TaskSchedule.isRecurring(job.kind)) {
                    recordRunOutcome(job.id, ok, err)
                }
                logOutcome("ran", job, ok, err)
            } catch (e: Exception) {
                LogBuffer.log("Task", "error id=$jobId (${e.javaClass.simpleName})")
            } finally {
                if (acquired) releaseRun(jobId)
                onComplete()
            }
        }
        true
    } catch (_: RejectedExecutionException) {
        LogBuffer.log("Task", "queue full id=$jobId")
        false
    }

    fun launchJobAsync(job: ScheduledJob, eventName: String, extraKwargs: Map<String, Any?>) {
        val runner = taskRunnerProvider() ?: run {
            LogBuffer.log("Task", "ev=$eventName id=${job.id} no runner attached")
            return
        }
        if (!tryAcquireRun(job)) {
            LogBuffer.log("Task", "skip overlap id=${job.id}")
            return
        }
        val kwargsJson = mergeKwargs(job.kwargsJson, eventName, extraKwargs)
        try {
            pool.execute {
                try {
                    if (isTasksBlocked()) {
                        LogBuffer.log("Task", "ev=$eventName id=${job.id} aborted (paused)")
                        return@execute
                    }
                    checkConditions(job)?.let { reason ->
                        LogBuffer.log("Task", "skipped id=${job.id} task=${job.taskId} reason=$reason")
                        return@execute
                    }
                    val (ok, err) = runner(job.id, job.taskId, job.argsJson, kwargsJson)
                    recordRunOutcome(job.id, ok, err)
                    logOutcome("ev=$eventName", job, ok, err)
                } catch (e: Exception) {
                    recordRunOutcome(job.id, false, e.javaClass.simpleName)
                    LogBuffer.log("Task", "ev=$eventName id=${job.id} exc=${e.javaClass.simpleName}")
                } finally {
                    releaseRun(job.id)
                }
            }
        } catch (_: RejectedExecutionException) {
            releaseRun(job.id)
            LogBuffer.log("Task", "queue full id=${job.id}")
        }
    }

    private fun mergeKwargs(rawJson: String, eventName: String, extraKwargs: Map<String, Any?>): String = try {
        val kw = JSONObject(rawJson)
        if (!kw.has("event")) kw.put("event", eventName)
        for ((k, v) in extraKwargs) {
            if (!kw.has(k)) kw.put(k, v ?: JSONObject.NULL)
        }
        kw.toString()
    } catch (_: Exception) {
        rawJson
    }

    private fun logOutcome(prefix: String, job: ScheduledJob, ok: Boolean, err: String?) {
        if (ok) {
            LogBuffer.log("Task", "$prefix id=${job.id} task=${job.taskId} ok")
        } else {
            LogBuffer.log("Task", "$prefix id=${job.id} task=${job.taskId} FAIL err=${err?.take(120) ?: "unknown"}")
        }
    }
}
