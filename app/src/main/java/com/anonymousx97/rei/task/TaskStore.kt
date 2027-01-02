package com.anonymousx97.rei.task

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

internal data class TaskFileMeta(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val enabled: Boolean,
    val allowMultiple: Boolean,
    val scheduleRaw: String?,
    val events: List<String>,
    val onLaunch: List<String>,
    val onLeave: List<String>,
    val env: List<String> = emptyList(),
    val conditions: TaskConditions = TaskConditions.NONE,
    val fileName: String,
    val path: String
)

internal data class ScheduledJob(
    val id: String,
    val taskId: String,
    val kind: String,
    val value: String,
    val argsJson: String = "[]",
    val kwargsJson: String = "{}",
    val enabled: Boolean = true,
    val paused: Boolean = false,
    val allowMultiple: Boolean = false,
    val nextRunAtMs: Long? = null,
    val lastRunAtMs: Long? = null,
    val runCount: Int = 0,
    val lastError: String? = null,
    val source: String = SOURCE_PLUGIN,
    val conditions: TaskConditions = TaskConditions.NONE
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("task_id", taskId)
        .put("kind", kind)
        .put("value", value)
        .put("args_json", argsJson)
        .put("kwargs_json", kwargsJson)
        .put("enabled", enabled)
        .put("paused", paused)
        .put("allow_multiple", allowMultiple)
        .put("next_run_at", nextRunAtMs ?: JSONObject.NULL)
        .put("last_run_at", lastRunAtMs ?: JSONObject.NULL)
        .put("run_count", runCount)
        .put("last_error", lastError ?: JSONObject.NULL)
        .put("source", source)
        .put("conditions", conditions.toJson())

    fun toPublicJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("task_id", taskId)
        .put("kind", kind)
        .put("value", value)
        .put("enabled", enabled)
        .put("paused", paused)
        .put("allow_multiple", allowMultiple)
        .put("next_run_at", nextRunAtMs ?: JSONObject.NULL)
        .put("last_run_at", lastRunAtMs ?: JSONObject.NULL)
        .put("run_count", runCount)
        .put("last_error", lastError ?: JSONObject.NULL)
        .put("source", source)
        .put("conditions", conditions.toJson())

    companion object {
        const val SOURCE_DECLARED = "declared"
        const val SOURCE_PLUGIN = "plugin"
        const val SOURCE_USER = "user"

        fun fromJson(obj: JSONObject): ScheduledJob? {
            val id = obj.optString("id", "").trim()
            val taskId = obj.optString("task_id", "").trim()
            val kind = obj.optString("kind", "").trim()
            val value = obj.optString("value", "").trim()
            if (id.isEmpty() || taskId.isEmpty() || kind.isEmpty() || value.isEmpty()) return null
            return ScheduledJob(
                id = id,
                taskId = taskId,
                kind = kind,
                value = value,
                argsJson = obj.optString("args_json", "[]").ifBlank { "[]" },
                kwargsJson = obj.optString("kwargs_json", "{}").ifBlank { "{}" },
                enabled = obj.optBoolean("enabled", true),
                paused = obj.optBoolean("paused", false),
                allowMultiple = obj.optBoolean("allow_multiple", false),
                nextRunAtMs = if (obj.isNull("next_run_at")) null else obj.optLong("next_run_at"),
                lastRunAtMs = if (obj.isNull("last_run_at")) null else obj.optLong("last_run_at"),
                runCount = obj.optInt("run_count", 0),
                lastError = if (obj.isNull("last_error")) null else obj.optString("last_error", "").takeIf { it.isNotEmpty() },
                source = obj.optString("source", SOURCE_PLUGIN),
                conditions = TaskConditions.fromJson(obj.optJSONObject("conditions"))
            )
        }
    }
}

/**
 * Persists scheduled/event task metadata in backup-excluded `tasks.xml`.
 * Never logs `argsJson` or `kwargsJson`.
 */
internal class TaskStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    companion object {
        const val PREFS_NAME = "tasks"
        private const val KEY_PREFIX = "job:"
    }

    @Synchronized
    fun put(job: ScheduledJob) {
        prefs.edit().putString(KEY_PREFIX + job.id, job.toJson().toString()).apply()
    }

    @Synchronized
    fun get(jobId: String): ScheduledJob? {
        val raw = try {
            prefs.getString(KEY_PREFIX + jobId, null)
        } catch (_: Exception) {
            return null
        } ?: return null
        return try {
            ScheduledJob.fromJson(JSONObject(raw))
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun remove(jobId: String): Boolean {
        val key = KEY_PREFIX + jobId
        if (!prefs.contains(key)) return false
        prefs.edit().remove(key).apply()
        return true
    }

    @Synchronized
    fun list(): List<ScheduledJob> {
        val all = try {
            prefs.all
        } catch (_: Exception) {
            return emptyList()
        }
        val out = ArrayList<ScheduledJob>()
        for ((key, value) in all) {
            if (!key.startsWith(KEY_PREFIX) || value !is String) continue
            try {
                ScheduledJob.fromJson(JSONObject(value))?.let(out::add)
            } catch (_: Exception) {
            }
        }
        out.sortWith(compareBy({ it.taskId }, { it.nextRunAtMs ?: Long.MAX_VALUE }, { it.id }))
        return out
    }
}
