package com.anonymousx97.rei.task

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import org.json.JSONObject
import java.util.Calendar

internal data class TaskConditions(
    val requireCharging: Boolean = false,
    val requireWifi: Boolean = false,
    val minBattery: Int? = null,
    val quietHours: String? = null
) {
    fun hasAny(): Boolean =
        requireCharging || requireWifi || (minBattery != null && minBattery > 0) || !quietHours.isNullOrBlank()

    fun toJson(): JSONObject = JSONObject()
        .put("require_charging", requireCharging)
        .put("require_wifi", requireWifi)
        .put("min_battery", minBattery ?: JSONObject.NULL)
        .put("quiet_hours", quietHours ?: JSONObject.NULL)

    companion object {
        val NONE = TaskConditions()

        fun fromJson(obj: JSONObject?): TaskConditions {
            if (obj == null) return NONE
            val minBat = if (obj.isNull("min_battery")) null else obj.optInt("min_battery", -1).takeIf { it in 1..100 }
            val quiet = if (obj.isNull("quiet_hours")) null else obj.optString("quiet_hours", "").trim()
                .takeIf { TaskConditionEvaluator.parseQuietHours(it) != null }
            return TaskConditions(
                requireCharging = obj.optBoolean("require_charging", false),
                requireWifi = obj.optBoolean("require_wifi", false),
                minBattery = minBat,
                quietHours = quiet
            )
        }
    }
}

internal data class DeviceConditionSnapshot(
    val isCharging: Boolean,
    val isUnmeteredNetwork: Boolean,
    val batteryPercent: Int,
    val minuteOfDay: Int
)

/**
 * Pure-Kotlin task condition guard evaluated before waking the `:python` worker.
 * Supports charging, Wi-Fi/unmetered network, minimum battery %, and `"HH:MM-HH:MM"` quiet hours.
 */
internal object TaskConditionEvaluator {
    private val QUIET_HOURS_RE = Regex("^(\\d{2}):(\\d{2})-(\\d{2}):(\\d{2})$")

    fun parseQuietHours(raw: String?): Pair<Int, Int>? {
        val text = raw?.trim().orEmpty()
        val match = QUIET_HOURS_RE.matchEntire(text) ?: return null
        val sh = match.groupValues[1].toIntOrNull() ?: return null
        val sm = match.groupValues[2].toIntOrNull() ?: return null
        val eh = match.groupValues[3].toIntOrNull() ?: return null
        val em = match.groupValues[4].toIntOrNull() ?: return null
        if (sh !in 0..23 || sm !in 0..59 || eh !in 0..23 || em !in 0..59) return null
        return (sh * 60 + sm) to (eh * 60 + em)
    }

    fun isInQuietHours(minuteOfDay: Int, startMinute: Int, endMinute: Int): Boolean {
        if (startMinute == endMinute) return false
        return if (startMinute < endMinute) {
            minuteOfDay in startMinute until endMinute
        } else {
            minuteOfDay >= startMinute || minuteOfDay < endMinute
        }
    }

    /** Returns `null` when all conditions pass, or a short reason string when skipped. */
    fun evaluate(conditions: TaskConditions, snapshot: DeviceConditionSnapshot): String? {
        if (!conditions.hasAny()) return null
        if (conditions.requireCharging && !snapshot.isCharging) return "not_charging"
        if (conditions.requireWifi && !snapshot.isUnmeteredNetwork) return "no_wifi"
        val minBat = conditions.minBattery
        if (minBat != null && minBat > 0 && snapshot.batteryPercent in 0 until minBat) {
            return "battery_${snapshot.batteryPercent}<$minBat"
        }
        val quietRange = parseQuietHours(conditions.quietHours)
        if (quietRange != null && isInQuietHours(snapshot.minuteOfDay, quietRange.first, quietRange.second)) {
            return "quiet_hours"
        }
        return null
    }

    fun snapshotFromContext(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ): DeviceConditionSnapshot {
        val batteryIntent = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Exception) {
            null
        }
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1

        val isUnmetered = isWifiOrUnmetered(context)
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return DeviceConditionSnapshot(
            isCharging = isCharging,
            isUnmeteredNetwork = isUnmetered,
            batteryPercent = batteryPct,
            minuteOfDay = minuteOfDay
        )
    }

    private fun isWifiOrUnmetered(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } else {
            @Suppress("DEPRECATION")
            val info = cm.activeNetworkInfo
            @Suppress("DEPRECATION")
            info != null && info.isConnected && info.type == ConnectivityManager.TYPE_WIFI
        }
    } catch (_: Exception) {
        false
    }
}
