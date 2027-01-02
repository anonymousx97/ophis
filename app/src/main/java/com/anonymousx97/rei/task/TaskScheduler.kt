package com.anonymousx97.rei.task

import android.content.Context
import com.anonymousx97.rei.manager.LogBuffer
import org.json.JSONArray

/**
 * Kotlin-owned facade coordinating `AlarmManager` scheduling ([TaskAlarmHelper]),
 * bounded background execution ([TaskExecutor]), declarative metadata sync ([TaskReconciler]),
 * and lock-free `@Volatile` event/app-transition dispatch.
 */
internal class TaskScheduler(
    context: Context,
    val store: TaskStore
) {
    private class DispatchIndex(
        val events: Map<String, List<ScheduledJob>>,
        val transitions: Map<Pair<String, String>, List<ScheduledJob>>,
        val hasTransitions: Boolean,
        val hasBroadcastEvents: Boolean,
        val hasNetworkEvents: Boolean,
        val hasAnyActiveJobs: Boolean
    ) {
        companion object {
            val EMPTY = DispatchIndex(emptyMap(), emptyMap(), false, false, false, false)
        }
    }

    private val alarms = TaskAlarmHelper(context)
    private val indexLock = Any()

    @Volatile
    private var dispatchIndex: DispatchIndex = DispatchIndex.EMPTY

    @Volatile
    var onIndexChanged: (() -> Unit)? = null

    @Volatile
    var taskRunner: ((jobId: String, taskId: String, argsJson: String, kwargsJson: String) -> Pair<Boolean, String?>)? = null

    @Volatile
    var isTasksBlocked: () -> Boolean = { false }

    @Volatile
    var taskMetaList: List<TaskFileMeta> = emptyList()
        private set

    private val appContext: Context = context.applicationContext ?: context
    private val executor = TaskExecutor(
        store = store,
        isTasksBlocked = { isTasksBlocked() },
        taskRunnerProvider = { taskRunner },
        rescheduleAfterFire = { job -> rescheduleAfterFire(job) },
        checkConditions = { job ->
            if (!job.conditions.hasAny()) null
            else TaskConditionEvaluator.evaluate(
                job.conditions,
                TaskConditionEvaluator.snapshotFromContext(appContext)
            )
        }
    )

    companion object {
        const val ACTION_TASK_FIRE = "com.anonymousx97.rei.action.TASK_FIRE"
        const val EXTRA_JOB_ID = "job_id"

        private val BROADCAST_EVENTS = setOf(
            "screen_on",
            "screen_off",
            "screen_unlock",
            "charging_connected",
            "charging_disconnected",
            "battery_low"
        )
        private val NETWORK_EVENTS = setOf("network_available", "network_lost")
    }

    fun tryAcquireRun(job: ScheduledJob): Boolean = executor.tryAcquireRun(job)

    fun releaseRun(jobId: String) = executor.releaseRun(jobId)

    fun isRunning(jobId: String): Boolean = executor.isRunning(jobId)

    /** Non-blocking checks for main-thread callers and conditional listener registration. */
    fun hasAppTransitionJobs(): Boolean = dispatchIndex.hasTransitions

    fun hasBroadcastEventJobs(): Boolean = dispatchIndex.hasBroadcastEvents

    fun hasNetworkEventJobs(): Boolean = dispatchIndex.hasNetworkEvents

    fun hasAnyActiveJobs(): Boolean = dispatchIndex.hasAnyActiveJobs

    /** Loads the in-memory dispatch snapshot from [store]; call off the main thread. */
    fun warmIndex() {
        rebuildIndex()
    }

    private fun rebuildIndex() {
        synchronized(indexLock) {
            val jobs = store.list()
            val evMap = HashMap<String, MutableList<ScheduledJob>>()
            val trMap = HashMap<Pair<String, String>, MutableList<ScheduledJob>>()
            var anyActive = false
            for (job in jobs) {
                if (!job.enabled || job.paused) continue
                anyActive = true
                when (job.kind) {
                    TaskSchedule.KIND_EVENT -> evMap.getOrPut(job.value) { ArrayList() }.add(job)
                    TaskSchedule.KIND_ON_LAUNCH, TaskSchedule.KIND_ON_LEAVE ->
                        trMap.getOrPut(job.kind to job.value) { ArrayList() }.add(job)
                }
            }
            dispatchIndex = DispatchIndex(
                events = evMap,
                transitions = trMap,
                hasTransitions = trMap.isNotEmpty(),
                hasBroadcastEvents = evMap.keys.any { it in BROADCAST_EVENTS },
                hasNetworkEvents = evMap.keys.any { it in NETWORK_EVENTS },
                hasAnyActiveJobs = anyActive
            )
        }
        onIndexChanged?.invoke()
    }

    fun schedule(job: ScheduledJob, nowMs: Long = System.currentTimeMillis()): ScheduledJob? {
        if (!TaskSchedule.isTimeBased(job.kind)) {
            val saved = job.copy(nextRunAtMs = null)
            store.put(saved)
            alarms.cancelAlarm(saved.id)
            rebuildIndex()
            LogBuffer.log("Task", "registered id=${saved.id} task=${saved.taskId} kind=${saved.kind}")
            return saved
        }
        val nextAt = TaskSchedule.initialNextRunAtMs(job.kind, job.value, nowMs) ?: return null
        val saved = job.copy(nextRunAtMs = nextAt)
        store.put(saved)
        rebuildIndex()
        if (saved.enabled && !saved.paused) alarms.setAlarm(saved.id, nextAt) else alarms.cancelAlarm(saved.id)
        LogBuffer.log("Task", "scheduled id=${saved.id} task=${saved.taskId} kind=${saved.kind}")
        return saved
    }

    fun cancel(jobId: String): Boolean {
        alarms.cancelAlarm(jobId)
        val removed = store.remove(jobId)
        if (removed) {
            rebuildIndex()
            LogBuffer.log("Task", "cancelled id=$jobId")
        }
        return removed
    }

    fun setPaused(jobId: String, paused: Boolean): Boolean {
        val job = store.get(jobId) ?: return false
        return if (paused) {
            alarms.cancelAlarm(jobId)
            store.put(job.copy(paused = true, nextRunAtMs = null))
            rebuildIndex()
            true
        } else {
            val nextAt = if (TaskSchedule.isTimeBased(job.kind)) {
                TaskSchedule.initialNextRunAtMs(job.kind, job.value)
            } else {
                null
            }
            val updated = job.copy(paused = false, nextRunAtMs = nextAt)
            store.put(updated)
            rebuildIndex()
            if (updated.enabled && nextAt != null) alarms.setAlarm(jobId, nextAt)
            true
        }
    }

    fun rescheduleAfterFire(job: ScheduledJob, nowMs: Long = System.currentTimeMillis()): ScheduledJob? {
        if (!TaskSchedule.isRecurring(job.kind)) {
            alarms.cancelAlarm(job.id)
            store.remove(job.id)
            rebuildIndex()
            return null
        }
        val nextAt = TaskSchedule.nextAfterFireMs(job.kind, job.value, nowMs) ?: run {
            alarms.cancelAlarm(job.id)
            store.remove(job.id)
            rebuildIndex()
            return null
        }
        val updated = job.copy(nextRunAtMs = nextAt)
        store.put(updated)
        rebuildIndex()
        if (updated.enabled && !updated.paused) alarms.setAlarm(job.id, nextAt)
        return updated
    }

    fun recordRunOutcome(jobId: String, ok: Boolean, errorSummary: String?) =
        executor.recordRunOutcome(jobId, ok, errorSummary)

    /** Re-arms all enabled future time alarms after boot/time/timezone changes (no catch-up bursts). */
    fun rescheduleAll() {
        val now = System.currentTimeMillis()
        var armed = 0
        for (job in store.list()) {
            if (!TaskSchedule.isTimeBased(job.kind)) continue
            if (!job.enabled || job.paused) {
                alarms.cancelAlarm(job.id)
                continue
            }
            val nextAt = TaskSchedule.initialNextRunAtMs(job.kind, job.value, now)
            if (nextAt == null) {
                alarms.cancelAlarm(job.id)
                store.remove(job.id)
                continue
            }
            store.put(job.copy(nextRunAtMs = nextAt))
            alarms.setAlarm(job.id, nextAt)
            armed++
        }
        rebuildIndex()
        LogBuffer.log("Task", "rescheduled count=$armed")
    }

    /** Fires all matching enabled event jobs from the lock-free snapshot (independent of Global Chat Allowlist). */
    fun dispatchEvent(eventName: String, extraKwargs: Map<String, Any?> = emptyMap()) {
        val targets = dispatchIndex.events[eventName] ?: return
        if (targets.isEmpty()) return
        if (isTasksBlocked()) {
            LogBuffer.log("Task", "ev=$eventName skipped (paused)")
            return
        }
        LogBuffer.log("Task", "ev=$eventName matched=${targets.size}")
        for (job in targets) executor.launchJobAsync(job, eventName, extraKwargs)
    }

    /** Fires `on_launch` / `on_leave` jobs from the lock-free snapshot (independent of Global Chat Allowlist). */
    fun dispatchAppTransition(kind: String, packageName: String) {
        if (packageName.isBlank()) return
        val targets = dispatchIndex.transitions[kind to packageName] ?: return
        if (targets.isEmpty()) return
        if (isTasksBlocked()) {
            LogBuffer.log("Task", "$kind pkg=$packageName skipped (paused)")
            return
        }
        val extra = mapOf("package" to packageName)
        LogBuffer.log("Task", "$kind pkg=$packageName matched=${targets.size}")
        for (job in targets) executor.launchJobAsync(job, kind, extra)
    }

    /** Submits alarm-triggered execution onto the bounded task executor; calls [onComplete] on exit. */
    fun submitAlarmJob(jobId: String, onComplete: () -> Unit): Boolean =
        executor.submitAlarmJob(jobId, onComplete)

    /** Reconciles declarative `SCHEDULE`, `EVENTS`, `ON_LAUNCH`, `ON_LEAVE` from `tasks/`. */
    fun reconcileDeclaredTasks(tasksArray: JSONArray) {
        taskMetaList = TaskReconciler.reconcile(
            tasksArray = tasksArray,
            store = store,
            schedule = { job, nowMs -> schedule(job, nowMs) },
            cancel = { id -> cancel(id) }
        )
        rebuildIndex()
    }
}
