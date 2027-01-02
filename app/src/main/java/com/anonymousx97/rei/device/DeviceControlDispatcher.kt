package com.anonymousx97.rei.device

import com.anonymousx97.rei.py.HostBridge
import org.json.JSONObject

/** Routes `sdk.device` JSON RPC actions to [DeviceController] with consistent error mapping. */
internal fun dispatchDeviceControl(
    controller: DeviceController,
    action: String,
    argJson: String?
): String {
    fun mapErr(err: String?): String = when (err) {
        DeviceController.ERR_WRITE_SETTINGS, DeviceController.ERR_DND_ACCESS -> HostBridge.CODE_PERMISSION_DENIED
        DeviceController.ERR_INVALID_ARGS -> HostBridge.CODE_INVALID_ARGS
        else -> HostBridge.CODE_ACTION_FAILED
    }
    return when (action) {
        "get_volume" -> {
            val (d, e) = controller.getVolume(argJson.orEmpty().ifBlank { "music" })
            if (d != null) HostBridge.okJson(d) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "set_volume" -> try {
            val obj = JSONObject(argJson.orEmpty())
            val (ok, e) = controller.setVolume(obj.optString("stream", "music"), obj.optInt("level", 0))
            if (ok) HostBridge.okJson(true) else HostBridge.errJson(mapErr(e), e ?: "failed")
        } catch (_: Exception) {
            HostBridge.errJson(HostBridge.CODE_INVALID_ARGS, "invalid_args")
        }
        "get_ringer_mode" -> {
            val (m, e) = controller.getRingerMode()
            if (m != null) HostBridge.okJson(m) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "set_ringer_mode" -> {
            val (ok, e) = controller.setRingerMode(argJson.orEmpty())
            if (ok) HostBridge.okJson(true) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "get_dnd" -> {
            val (m, e) = controller.getDnd()
            if (m != null) HostBridge.okJson(m) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "set_dnd" -> {
            val (ok, e) = controller.setDnd(argJson.orEmpty())
            if (ok) HostBridge.okJson(true) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "get_brightness" -> {
            val (v, e) = controller.getBrightness()
            if (v != null) HostBridge.okJson(v) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "set_brightness" -> {
            val v = argJson?.toIntOrNull() ?: return HostBridge.errJson(HostBridge.CODE_INVALID_ARGS, "invalid_args")
            val (ok, e) = controller.setBrightness(v)
            if (ok) HostBridge.okJson(true) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "get_auto_brightness" -> {
            val (v, e) = controller.getAutoBrightness()
            if (v != null) HostBridge.okJson(v) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "set_auto_brightness" -> {
            val (ok, e) = controller.setAutoBrightness(argJson == "true")
            if (ok) HostBridge.okJson(true) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "get_screen_timeout" -> {
            val (v, e) = controller.getScreenTimeout()
            if (v != null) HostBridge.okJson(v) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "set_screen_timeout" -> {
            val v = argJson?.toIntOrNull() ?: return HostBridge.errJson(HostBridge.CODE_INVALID_ARGS, "invalid_args")
            val (ok, e) = controller.setScreenTimeout(v)
            if (ok) HostBridge.okJson(true) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "get_auto_rotate" -> {
            val (v, e) = controller.getAutoRotate()
            if (v != null) HostBridge.okJson(v) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "set_auto_rotate" -> {
            val (ok, e) = controller.setAutoRotate(argJson == "true")
            if (ok) HostBridge.okJson(true) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "set_flashlight" -> {
            val (ok, e) = controller.setFlashlight(argJson == "true")
            if (ok) HostBridge.okJson(true) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "get_battery" -> {
            val (d, e) = controller.getBattery()
            if (d != null) HostBridge.okJson(d) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        "get_network" -> {
            val (d, e) = controller.getNetwork()
            if (d != null) HostBridge.okJson(d) else HostBridge.errJson(mapErr(e), e ?: "failed")
        }
        else -> HostBridge.errJson(HostBridge.CODE_INVALID_ARGS, "unknown_device_action")
    }
}
