package com.anonymousx97.ophis.task

import java.util.Calendar

/**
 * Pure-Kotlin schedule next-run calculator (`every`, `after`, `at`, `cron`) plus event & app
 * transition trigger constants. Keeps reboot rescheduling fast and Python-free (`minSdk = 24`).
 */
internal object TaskSchedule {
    const val KIND_EVERY = "every"
    const val KIND_AFTER = "after"
    const val KIND_AT = "at"
    const val KIND_CRON = "cron"
    const val KIND_EVENT = "event"
    const val KIND_ON_LAUNCH = "on_launch"
    const val KIND_ON_LEAVE = "on_leave"

    const val MIN_INTERVAL_SECONDS = 5L
    private const val MAX_CRON_SEARCH_MINUTES = 366 * 24 * 60
    private const val MAX_CRON_SEARCH_MS = 366L * 24L * 60L * 60L * 1000L

    val SUPPORTED_EVENTS: List<String> = listOf(
        "boot",
        "app_updated",
        "screen_on",
        "screen_off",
        "screen_unlock",
        "charging_connected",
        "charging_disconnected",
        "battery_low",
        "network_available",
        "network_lost",
        "share_received",
        "global_resume"
    )

    fun isTimeBased(kind: String): Boolean =
        kind == KIND_EVERY || kind == KIND_AFTER || kind == KIND_AT || kind == KIND_CRON

    fun isRecurring(kind: String): Boolean = kind == KIND_EVERY || kind == KIND_CRON

    fun initialNextRunAtMs(kind: String, value: String, nowMs: Long = System.currentTimeMillis()): Long? =
        when (kind) {
            KIND_EVERY -> {
                val sec = value.toLongOrNull()?.coerceAtLeast(MIN_INTERVAL_SECONDS) ?: return null
                nowMs + sec * 1_000L
            }
            KIND_AFTER -> {
                val sec = value.toLongOrNull()?.coerceAtLeast(1L) ?: return null
                nowMs + sec * 1_000L
            }
            KIND_AT -> {
                val atSec = value.toDoubleOrNull() ?: return null
                val atMs = (atSec * 1_000.0).toLong()
                if (atMs > nowMs) atMs else null
            }
            KIND_CRON -> nextCronMs(value, nowMs)
            else -> null
        }

    fun nextAfterFireMs(kind: String, value: String, nowMs: Long = System.currentTimeMillis()): Long? =
        when (kind) {
            KIND_EVERY -> initialNextRunAtMs(KIND_EVERY, value, nowMs)
            KIND_CRON -> nextCronMs(value, nowMs)
            else -> null
        }

    fun nextCronMs(expr: String, afterMs: Long): Long? {
        val fields = expr.trim().split(Regex("\\s+"))
        if (fields.size != 5) return null
        val minutes = parseField(fields[0], 0, 59, isDow = false) ?: return null
        val hours = parseField(fields[1], 0, 23, isDow = false) ?: return null
        val doms = parseField(fields[2], 1, 31, isDow = false) ?: return null
        val months = parseField(fields[3], 1, 12, isDow = false) ?: return null
        val dows = parseField(fields[4], 0, 6, isDow = true) ?: return null

        val cal = Calendar.getInstance().apply {
            timeInMillis = afterMs
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MINUTE, 1)
        }

        val domWild = fields[2] == "*"
        val dowWild = fields[4] == "*"
        val deadlineMs = afterMs + MAX_CRON_SEARCH_MS

        for (i in 0 until MAX_CRON_SEARCH_MINUTES) {
            if (cal.timeInMillis > deadlineMs) return null
            val month = cal.get(Calendar.MONTH) + 1
            if (month !in months) {
                cal.add(Calendar.MONTH, 1)
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                continue
            }
            val dom = cal.get(Calendar.DAY_OF_MONTH)
            val dow = cal.get(Calendar.DAY_OF_WEEK) - 1
            val dayMatch = when {
                domWild && dowWild -> true
                domWild -> dow in dows
                dowWild -> dom in doms
                else -> (dom in doms) || (dow in dows)
            }
            if (!dayMatch) {
                cal.add(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                continue
            }
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            if (hour !in hours) {
                cal.add(Calendar.HOUR_OF_DAY, 1)
                cal.set(Calendar.MINUTE, 0)
                continue
            }
            val minute = cal.get(Calendar.MINUTE)
            if (minute in minutes) {
                return cal.timeInMillis
            }
            cal.add(Calendar.MINUTE, 1)
        }
        return null
    }

    private fun parseField(raw: String, min: Int, max: Int, isDow: Boolean): Set<Int>? {
        val out = HashSet<Int>()
        for (part in raw.split(',')) {
            val token = part.trim()
            if (token.isEmpty()) return null
            val stepSplit = token.split('/')
            if (stepSplit.size > 2) return null
            val step = if (stepSplit.size == 2) {
                stepSplit[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
            } else {
                1
            }
            val rangePart = stepSplit[0]
            val (start, end) = when {
                rangePart == "*" -> min to max
                '-' in rangePart -> {
                    val bounds = rangePart.split('-')
                    if (bounds.size != 2) return null
                    val s = normalizeValue(bounds[0].toIntOrNull() ?: return null, isDow)
                    val e = normalizeValue(bounds[1].toIntOrNull() ?: return null, isDow)
                    if (s < min || e > max || s > e) return null
                    s to e
                }
                else -> {
                    val v = normalizeValue(rangePart.toIntOrNull() ?: return null, isDow)
                    if (v < min || v > max) return null
                    v to (if (stepSplit.size == 2) max else v)
                }
            }
            var cur = start
            while (cur <= end) {
                out.add(cur)
                cur += step
            }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    private fun normalizeValue(v: Int, isDow: Boolean): Int = if (isDow && v == 7) 0 else v
}
