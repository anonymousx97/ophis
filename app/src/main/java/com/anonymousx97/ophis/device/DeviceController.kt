package com.anonymousx97.ophis.device

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.Settings
import org.json.JSONObject

/**
 * Built-in Android device control gateway exposed to Python `sdk.device` via [HostBridge].
 *
 * Zero extra dependencies; `minSdk = 24` compatible. Returns `(data, null)` on success or
 * `(null, errorReason)` when a system permission/toggle is missing or unsupported.
 */
internal class DeviceController(context: Context) {
    private val appContext = context.applicationContext

    companion object {
        const val ERR_WRITE_SETTINGS = "write_settings_required"
        const val ERR_DND_ACCESS = "dnd_access_required"
        const val ERR_UNSUPPORTED = "unsupported"
        const val ERR_INVALID_ARGS = "invalid_args"
        const val ERR_FAILED = "action_failed"
    }

    fun canWriteSettings(): Boolean = try {
        Settings.System.canWrite(appContext)
    } catch (_: Exception) {
        false
    }

    fun hasDndAccess(): Boolean = try {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.isNotificationPolicyAccessGranted == true
    } catch (_: Exception) {
        false
    }

    private fun resolveStream(name: String): Int? = when (name.trim().lowercase()) {
        "music", "media" -> AudioManager.STREAM_MUSIC
        "ring", "ringer" -> AudioManager.STREAM_RING
        "notification", "notif" -> AudioManager.STREAM_NOTIFICATION
        "alarm" -> AudioManager.STREAM_ALARM
        "call", "voice" -> AudioManager.STREAM_VOICE_CALL
        else -> null
    }

    fun getVolume(streamName: String): Pair<JSONObject?, String?> {
        val stream = resolveStream(streamName) ?: return null to ERR_INVALID_ARGS
        return try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return null to ERR_FAILED
            JSONObject()
                .put("stream", streamName.trim().lowercase())
                .put("level", am.getStreamVolume(stream))
                .put("max", am.getStreamMaxVolume(stream)) to null
        } catch (_: Exception) {
            null to ERR_FAILED
        }
    }

    fun setVolume(streamName: String, level: Int): Pair<Boolean, String?> {
        val stream = resolveStream(streamName) ?: return false to ERR_INVALID_ARGS
        return try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return false to ERR_FAILED
            val max = am.getStreamMaxVolume(stream)
            val clamped = level.coerceIn(0, max)
            am.setStreamVolume(stream, clamped, 0)
            true to null
        } catch (_: SecurityException) {
            false to ERR_DND_ACCESS
        } catch (_: Exception) {
            false to ERR_FAILED
        }
    }

    fun getRingerMode(): Pair<String?, String?> = try {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return null to ERR_FAILED
        val mode = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        mode to null
    } catch (_: Exception) {
        null to ERR_FAILED
    }

    fun setRingerMode(mode: String): Pair<Boolean, String?> {
        val target = when (mode.trim().lowercase()) {
            "silent" -> AudioManager.RINGER_MODE_SILENT
            "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
            "normal" -> AudioManager.RINGER_MODE_NORMAL
            else -> return false to ERR_INVALID_ARGS
        }
        return try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return false to ERR_FAILED
            if (target == AudioManager.RINGER_MODE_SILENT && !hasDndAccess()) {
                return false to ERR_DND_ACCESS
            }
            am.ringerMode = target
            true to null
        } catch (_: SecurityException) {
            false to ERR_DND_ACCESS
        } catch (_: Exception) {
            false to ERR_FAILED
        }
    }

    fun getDnd(): Pair<String?, String?> = try {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return null to ERR_FAILED
        val mode = when (nm.currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "priority"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms"
            NotificationManager.INTERRUPTION_FILTER_NONE -> "none"
            else -> "off"
        }
        mode to null
    } catch (_: Exception) {
        null to ERR_FAILED
    }

    fun setDnd(mode: String): Pair<Boolean, String?> {
        val filter = when (mode.trim().lowercase()) {
            "off", "all" -> NotificationManager.INTERRUPTION_FILTER_ALL
            "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
            "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
            "none", "total" -> NotificationManager.INTERRUPTION_FILTER_NONE
            else -> return false to ERR_INVALID_ARGS
        }
        if (!hasDndAccess()) return false to ERR_DND_ACCESS
        return try {
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false to ERR_FAILED
            nm.setInterruptionFilter(filter)
            true to null
        } catch (_: SecurityException) {
            false to ERR_DND_ACCESS
        } catch (_: Exception) {
            false to ERR_FAILED
        }
    }

    fun getBrightness(): Pair<Int?, String?> = try {
        Settings.System.getInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS) to null
    } catch (_: Exception) {
        null to ERR_FAILED
    }

    fun setBrightness(level: Int): Pair<Boolean, String?> {
        if (!canWriteSettings()) return false to ERR_WRITE_SETTINGS
        return try {
            Settings.System.putInt(
                appContext.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                level.coerceIn(0, 255)
            )
            true to null
        } catch (_: SecurityException) {
            false to ERR_WRITE_SETTINGS
        } catch (_: Exception) {
            false to ERR_FAILED
        }
    }

    fun getAutoBrightness(): Pair<Boolean?, String?> = try {
        val mode = Settings.System.getInt(
            appContext.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE
        )
        (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) to null
    } catch (_: Exception) {
        null to ERR_FAILED
    }

    fun setAutoBrightness(enabled: Boolean): Pair<Boolean, String?> {
        if (!canWriteSettings()) return false to ERR_WRITE_SETTINGS
        return try {
            val mode = if (enabled) {
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            } else {
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            }
            Settings.System.putInt(
                appContext.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                mode
            )
            true to null
        } catch (_: SecurityException) {
            false to ERR_WRITE_SETTINGS
        } catch (_: Exception) {
            false to ERR_FAILED
        }
    }

    fun getScreenTimeout(): Pair<Int?, String?> = try {
        val ms = Settings.System.getInt(appContext.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT)
        (ms / 1_000) to null
    } catch (_: Exception) {
        null to ERR_FAILED
    }

    fun setScreenTimeout(seconds: Int): Pair<Boolean, String?> {
        if (!canWriteSettings()) return false to ERR_WRITE_SETTINGS
        return try {
            val ms = seconds.coerceIn(5, 3_600) * 1_000
            Settings.System.putInt(
                appContext.contentResolver,
                Settings.System.SCREEN_OFF_TIMEOUT,
                ms
            )
            true to null
        } catch (_: SecurityException) {
            false to ERR_WRITE_SETTINGS
        } catch (_: Exception) {
            false to ERR_FAILED
        }
    }

    fun getAutoRotate(): Pair<Boolean?, String?> = try {
        val v = Settings.System.getInt(
            appContext.contentResolver,
            Settings.System.ACCELEROMETER_ROTATION
        )
        (v == 1) to null
    } catch (_: Exception) {
        null to ERR_FAILED
    }

    fun setAutoRotate(enabled: Boolean): Pair<Boolean, String?> {
        if (!canWriteSettings()) return false to ERR_WRITE_SETTINGS
        return try {
            Settings.System.putInt(
                appContext.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                if (enabled) 1 else 0
            )
            true to null
        } catch (_: SecurityException) {
            false to ERR_WRITE_SETTINGS
        } catch (_: Exception) {
            false to ERR_FAILED
        }
    }

    fun setFlashlight(enabled: Boolean): Pair<Boolean, String?> = try {
        val cm = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return false to ERR_UNSUPPORTED
        val cameraId = cm.cameraIdList.firstOrNull { id ->
            try {
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } catch (_: Exception) {
                false
            }
        } ?: return false to ERR_UNSUPPORTED
        cm.setTorchMode(cameraId, enabled)
        true to null
    } catch (_: Exception) {
        false to ERR_FAILED
    }

    fun getBattery(): Pair<JSONObject?, String?> = try {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null to ERR_FAILED
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100 / scale) else -1
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0
        JSONObject()
            .put("level", pct)
            .put("charging", charging)
            .put("plugged", plugged != 0)
            .put("temp_c", tempTenths / 10.0) to null
    } catch (_: Exception) {
        null to ERR_FAILED
    }

    fun getNetwork(): Pair<JSONObject?, String?> = try {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null to ERR_FAILED
        val active = cm.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val type = when {
            caps == null || !connected -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        JSONObject()
            .put("connected", connected)
            .put("type", type) to null
    } catch (_: Exception) {
        null to ERR_FAILED
    }
}
