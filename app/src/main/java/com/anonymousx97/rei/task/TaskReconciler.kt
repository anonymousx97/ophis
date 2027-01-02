package com.anonymousx97.rei.task

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reconciles declarative `SCHEDULE`, `EVENTS`, `ON_LAUNCH`, and `ON_LEAVE` metadata from
 * `filesDir/python/tasks/` into [TaskStore] without touching custom/plugin jobs.
 */
internal object TaskReconciler {

    fun reconcile(
        tasksArray: JSONArray,
        store: TaskStore,
        schedule: (ScheduledJob, Long) -> ScheduledJob?,
        cancel: (String) -> Boolean
    ): List<TaskFileMeta> {
        val activeDeclaredIds = HashSet<String>()
        val metas = ArrayList<TaskFileMeta>()
        val now = System.currentTimeMillis()

        for (i in 0 until tasksArray.length()) {
            val obj = tasksArray.optJSONObject(i) ?: continue
            val taskId = obj.optString("id", "").trim()
            if (taskId.isEmpty()) continue
            val enabled = obj.optBoolean("enabled", true)
            val allowMultiple = obj.optBoolean("allow_multiple", false)
            val events = obj.optJSONArray("events").toStringList()
            val onLaunch = obj.optJSONArray("on_launch").toStringList()
            val onLeave = obj.optJSONArray("on_leave").toStringList()
            val envKeys = obj.optJSONArray("env").toStringList()
            val rawSched = obj.opt("schedule").takeUnless { it == null || it === JSONObject.NULL }
            val conditions = TaskConditions.fromJson(obj)

            metas.add(
                TaskFileMeta(
                    id = taskId,
                    name = obj.optString("name", taskId).ifBlank { taskId },
                    version = obj.optString("version", "1.0.0"),
                    description = obj.optString("description", ""),
                    enabled = enabled,
                    allowMultiple = allowMultiple,
                    scheduleRaw = rawSched?.toString(),
                    events = events,
                    onLaunch = onLaunch,
                    onLeave = onLeave,
                    env = envKeys,
                    conditions = conditions,
                    fileName = obj.optString("file", "$taskId.py"),
                    path = obj.optString("path", "")
                )
            )

            parseDeclaredSchedule(rawSched)?.let { sched ->
                upsertDeclared(
                    "task:$taskId:sched", taskId, sched.first, sched.second,
                    enabled, allowMultiple, conditions, now, activeDeclaredIds, store, schedule
                )
            }
            for (ev in events) {
                if (ev !in TaskSchedule.SUPPORTED_EVENTS) continue
                upsertDeclared(
                    "task:$taskId:ev:$ev", taskId, TaskSchedule.KIND_EVENT, ev,
                    enabled, allowMultiple, conditions, now, activeDeclaredIds, store, schedule
                )
            }
            for (pkg in onLaunch) {
                upsertDeclared(
                    "task:$taskId:launch:$pkg", taskId, TaskSchedule.KIND_ON_LAUNCH, pkg,
                    enabled, allowMultiple, conditions, now, activeDeclaredIds, store, schedule
                )
            }
            for (pkg in onLeave) {
                upsertDeclared(
                    "task:$taskId:leave:$pkg", taskId, TaskSchedule.KIND_ON_LEAVE, pkg,
                    enabled, allowMultiple, conditions, now, activeDeclaredIds, store, schedule
                )
            }
        }

        for (existing in store.list()) {
            if (existing.source == ScheduledJob.SOURCE_DECLARED && existing.id !in activeDeclaredIds) {
                cancel(existing.id)
            }
        }
        return metas
    }

    private fun upsertDeclared(
        jobId: String,
        taskId: String,
        kind: String,
        value: String,
        enabled: Boolean,
        allowMultiple: Boolean,
        conditions: TaskConditions,
        nowMs: Long,
        activeIds: MutableSet<String>,
        store: TaskStore,
        schedule: (ScheduledJob, Long) -> ScheduledJob?
    ) {
        activeIds.add(jobId)
        val existing = store.get(jobId)
        if (existing != null &&
            existing.kind == kind &&
            existing.value == value &&
            existing.enabled == enabled &&
            existing.allowMultiple == allowMultiple &&
            existing.conditions == conditions
        ) {
            if (TaskSchedule.isTimeBased(kind) && enabled && !existing.paused && existing.nextRunAtMs == null) {
                schedule(existing, nowMs)
            }
            return
        }
        schedule(
            ScheduledJob(
                id = jobId,
                taskId = taskId,
                kind = kind,
                value = value,
                enabled = enabled,
                paused = existing?.paused ?: false,
                allowMultiple = allowMultiple,
                lastRunAtMs = existing?.lastRunAtMs,
                runCount = existing?.runCount ?: 0,
                source = ScheduledJob.SOURCE_DECLARED,
                conditions = conditions
            ),
            nowMs
        )
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val out = LinkedHashSet<String>()
        for (i in 0 until length()) {
            val s = optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out.toList()
    }

    private fun parseDeclaredSchedule(raw: Any?): Pair<String, String>? = when (raw) {
        is String -> raw.trim().takeIf { it.isNotEmpty() }?.let { TaskSchedule.KIND_CRON to it }
        is JSONObject -> when {
            raw.has("cron") -> raw.optString("cron", "").trim().takeIf { it.isNotEmpty() }
                ?.let { TaskSchedule.KIND_CRON to it }
            raw.has("every") -> raw.optLong("every", 0L).takeIf { it > 0L }
                ?.let { TaskSchedule.KIND_EVERY to it.toString() }
            raw.has("after") -> raw.optLong("after", 0L).takeIf { it > 0L }
                ?.let { TaskSchedule.KIND_AFTER to it.toString() }
            raw.has("at") -> raw.optDouble("at", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
                ?.let { TaskSchedule.KIND_AT to it.toString() }
            else -> null
        }
        else -> null
    }
}
