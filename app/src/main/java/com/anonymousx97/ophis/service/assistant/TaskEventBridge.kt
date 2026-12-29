package com.anonymousx97.ophis.service.assistant

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.LogBuffer
import com.anonymousx97.ophis.task.TaskSchedule

/**
 * Conditionally registers system broadcasts (`screen_*`, `charging_*`, `battery_low`) and
 * `ConnectivityManager.NetworkCallback` ONLY when active tasks (including `sdk.jobs`) need them,
 * plus off-thread, 5 s debounced `on_launch` / `on_leave` with floating/split/DeX skip and
 * Doze-safe `screen_unlock` settle handling.
 *
 * If only `clearOnLock` is enabled with no tasks, registers strictly `ACTION_SCREEN_OFF`.
 */
internal class TaskEventBridge(
    private val service: AccessibilityService,
    private val handler: Handler,
    private val appProvider: () -> OphisApp?,
    private val isDestroyed: () -> Boolean,
    private val isReady: () -> Boolean,
    private val onScreenOff: () -> Unit
) {
    companion object {
        private const val IME_CACHE_TTL_MS = 60_000L
        const val TRANSITION_DEBOUNCE_MS = 5_000L
        private const val UNLOCK_SETTLE_DELAY_MS = 2_500L
        private const val NETWORK_DEBOUNCE_MS = 2_500L
        private const val FULLSCREEN_WIDTH_RATIO = 0.90f
        private const val FULLSCREEN_HEIGHT_RATIO = 0.78f

        private const val RX_NONE = 0
        private const val RX_SCREEN_OFF_ONLY = 1
        private const val RX_FULL = 2
    }

    private val regLock = Any()

    @Volatile
    private var lastStablePkg: String? = null

    fun peekCachedImePackage(): String? = cachedImePkg?.takeIf { it.isNotBlank() }

    /** Populates [cachedImePkg] off-thread so overlay dismissal never kills keyboard switches. */
    fun warmImePackageCache() {
        try {
            val ime = Settings.Secure.getString(
                service.contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD
            )
            cachedImePkg = ime?.substringBefore('/').orEmpty()
            cachedImeReadAtMs = SystemClock.elapsedRealtime()
        } catch (_: Exception) {
        }
    }

    @Volatile
    private var receiverMode = RX_NONE

    @Volatile
    private var networkCallbackRegistered = false

    @Volatile
    private var cachedImePkg: String? = null

    @Volatile
    private var cachedImeReadAtMs: Long = 0L

    @Volatile
    private var pendingTransitionRunnable: Runnable? = null

    @Volatile
    private var pendingUnlockRunnable: Runnable? = null

    @Volatile
    private var pendingNetworkRunnable: Runnable? = null

    private val taskEventsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val app = appProvider() ?: return
            if (isDestroyed()) return
            val action = intent?.action ?: return
            if (action == Intent.ACTION_SCREEN_OFF) {
                cancelPendingWork()
                onScreenOff()
                if (isReady() && !app.securityGuard.isTasksBlocked()) {
                    LogBuffer.log("Task", "rx=screen_off")
                    app.taskScheduler.dispatchEvent("screen_off")
                }
                return
            }
            if (!isReady() || app.securityGuard.isTasksBlocked()) return
            when (action) {
                Intent.ACTION_USER_PRESENT -> scheduleUnlockDispatch()
                Intent.ACTION_SCREEN_ON -> {
                    LogBuffer.log("Task", "rx=screen_on")
                    app.taskScheduler.dispatchEvent("screen_on")
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    LogBuffer.log("Task", "rx=charging_connected")
                    app.taskScheduler.dispatchEvent("charging_connected")
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    LogBuffer.log("Task", "rx=charging_disconnected")
                    app.taskScheduler.dispatchEvent("charging_disconnected")
                }
                Intent.ACTION_BATTERY_LOW -> {
                    LogBuffer.log("Task", "rx=battery_low")
                    app.taskScheduler.dispatchEvent("battery_low")
                }
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val app = appProvider() ?: return
            if (isDestroyed() || !isReady() || app.securityGuard.isTasksBlocked()) return
            try {
                val cm = service.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val caps = cm?.getNetworkCapabilities(network)
                val type = when {
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
                    else -> "other"
                }
                scheduleNetworkEvent("network_available", mapOf("network_type" to type))
            } catch (e: Exception) {
                LogBuffer.log("Task", "netcb avail error (${e.javaClass.simpleName})")
            }
        }

        override fun onLost(network: Network) {
            val app = appProvider() ?: return
            if (isDestroyed() || !isReady() || app.securityGuard.isTasksBlocked()) return
            try {
                scheduleNetworkEvent("network_lost", emptyMap())
            } catch (e: Exception) {
                LogBuffer.log("Task", "netcb lost error (${e.javaClass.simpleName})")
            }
        }
    }

    /** Registers only the listeners needed by currently active tasks or clear-on-lock. */
    fun syncRegistrations() {
        val app = appProvider() ?: run {
            unregister()
            return
        }
        if (isDestroyed()) {
            unregister()
            return
        }
        val ready = isReady()
        val tasksActive = ready && !app.securityGuard.isTasksBlocked()
        val wantFullRx = tasksActive &&
            (app.taskScheduler.hasBroadcastEventJobs() || app.taskScheduler.hasAppTransitionJobs())
        val wantScreenOffOnly = !wantFullRx && app.ramPolicy.isClearOnLockEnabled()
        val desiredMode = when {
            wantFullRx -> RX_FULL
            wantScreenOffOnly -> RX_SCREEN_OFF_ONLY
            else -> RX_NONE
        }
        val wantNetwork = tasksActive && app.taskScheduler.hasNetworkEventJobs()

        synchronized(regLock) {
            if (receiverMode != desiredMode) {
                unregisterReceiverLocked()
                if (desiredMode != RX_NONE) {
                    val filter = IntentFilter().apply {
                        addAction(Intent.ACTION_SCREEN_OFF)
                        if (desiredMode == RX_FULL) {
                            addAction(Intent.ACTION_SCREEN_ON)
                            addAction(Intent.ACTION_USER_PRESENT)
                            addAction(Intent.ACTION_POWER_CONNECTED)
                            addAction(Intent.ACTION_POWER_DISCONNECTED)
                            addAction(Intent.ACTION_BATTERY_LOW)
                        }
                    }
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            service.registerReceiver(taskEventsReceiver, filter, Context.RECEIVER_EXPORTED)
                        } else {
                            service.registerReceiver(taskEventsReceiver, filter)
                        }
                        receiverMode = desiredMode
                        LogBuffer.log("Task", "rx registered mode=$desiredMode")
                    } catch (e: Exception) {
                        LogBuffer.log("Task", "receiver reg failed (${e.javaClass.simpleName})")
                    }
                }
            }

            if (wantNetwork && !networkCallbackRegistered) {
                try {
                    val cm = service.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    cm?.registerDefaultNetworkCallback(networkCallback)
                    networkCallbackRegistered = true
                    LogBuffer.log("Task", "netcb registered")
                } catch (e: Exception) {
                    LogBuffer.log("Task", "netcb reg failed (${e.javaClass.simpleName})")
                }
            } else if (!wantNetwork && networkCallbackRegistered) {
                unregisterNetworkLocked()
            }
        }
        if (!tasksActive || !app.taskScheduler.hasAppTransitionJobs()) {
            cancelPendingWork()
        }
    }

    fun unregister() {
        cancelPendingWork()
        synchronized(regLock) {
            unregisterReceiverLocked()
            unregisterNetworkLocked()
        }
    }

    fun cancelPendingWork() {
        pendingTransitionRunnable?.let { handler.removeCallbacks(it) }
        pendingTransitionRunnable = null
        pendingUnlockRunnable?.let { handler.removeCallbacks(it) }
        pendingUnlockRunnable = null
        pendingNetworkRunnable?.let { handler.removeCallbacks(it) }
        pendingNetworkRunnable = null
    }

    /**
     * Schedules a single debounced transition check (5 s). All Binder IPC (`rootInActiveWindow`,
     * bounds check, `Settings.Secure` IME lookup) runs strictly on `backendExecutor`.
     */
    fun handleForegroundTransition(eventPkg: String?) {
        val app = appProvider() ?: return
        if (isDestroyed() || !isReady() || app.securityGuard.isTasksBlocked()) return
        if (!app.taskScheduler.hasAppTransitionJobs()) return
        val pkg = eventPkg?.takeIf { it.isNotBlank() } ?: return
        if (pkg == "com.android.systemui" || pkg == service.packageName) return

        pendingTransitionRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            pendingTransitionRunnable = null
            val liveApp = appProvider() ?: return@Runnable
            if (isDestroyed() || !isReady() || liveApp.securityGuard.isTasksBlocked()) return@Runnable
            if (!liveApp.taskScheduler.hasAppTransitionJobs()) return@Runnable
            liveApp.backendExecutor.execute { processSettledTransition(liveApp, pkg) }
        }
        pendingTransitionRunnable = r
        handler.postDelayed(r, TRANSITION_DEBOUNCE_MS)
    }

    private fun scheduleUnlockDispatch() {
        pendingUnlockRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            pendingUnlockRunnable = null
            val app = appProvider() ?: return@Runnable
            if (isDestroyed() || !isReady() || app.securityGuard.isTasksBlocked()) return@Runnable
            app.backendExecutor.execute {
                if (isDestroyed() || !isReady() || app.securityGuard.isTasksBlocked()) return@execute
                val pm = service.getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null && !pm.isInteractive) return@execute
                LogBuffer.log("Task", "rx=screen_unlock")
                app.taskScheduler.dispatchEvent("screen_unlock")
            }
        }
        pendingUnlockRunnable = r
        handler.postDelayed(r, UNLOCK_SETTLE_DELAY_MS)
    }

    private fun scheduleNetworkEvent(eventName: String, extra: Map<String, Any?>) {
        pendingNetworkRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            pendingNetworkRunnable = null
            val app = appProvider() ?: return@Runnable
            if (isDestroyed() || !isReady() || app.securityGuard.isTasksBlocked()) return@Runnable
            app.taskScheduler.dispatchEvent(eventName, extra)
        }
        pendingNetworkRunnable = r
        handler.postDelayed(r, NETWORK_DEBOUNCE_MS)
    }

    private fun processSettledTransition(app: OphisApp, fallbackPkg: String) {
        if (isDestroyed() || !isReady() || app.securityGuard.isTasksBlocked()) return
        if (!app.taskScheduler.hasAppTransitionJobs()) return
        val pm = service.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) return

        val (activePkg, isMultiWindow) = readFocusedWindowInfo()
        if (isMultiWindow) {
            LogBuffer.log("Task", "transition skipped (floating/split/dex)")
            return
        }
        val pkg = (activePkg ?: fallbackPkg).takeIf { it.isNotBlank() } ?: return
        if (isTransientSystemPackage(pkg)) return
        val prev = lastStablePkg
        // Same app (e.g. rapid bounce or waking from sleep on the same app) -> no-op.
        if (prev == pkg) return
        lastStablePkg = pkg
        if (!prev.isNullOrBlank()) {
            app.taskScheduler.dispatchAppTransition(TaskSchedule.KIND_ON_LEAVE, prev)
        }
        app.taskScheduler.dispatchAppTransition(TaskSchedule.KIND_ON_LAUNCH, pkg)
    }

    /** Runs off-thread only. Returns `(focusedPkg, isFloatingSplitOrDex)`. */
    private fun readFocusedWindowInfo(): Pair<String?, Boolean> {
        if (isNonPhoneDesktopMode()) return null to true
        val root = try {
            service.rootInActiveWindow
        } catch (_: Exception) {
            return null to false
        } ?: return null to false
        return try {
            val pkg = root.packageName?.toString()
            val winBounds = Rect()
            root.getBoundsInScreen(winBounds)
            val multiWindow = isSmallerThanFullscreen(winBounds)
            pkg to multiWindow
        } catch (_: Exception) {
            null to false
        } finally {
            root.safeRecycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun isNonPhoneDesktopMode(): Boolean = try {
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val display = wm?.defaultDisplay
        if (display != null && display.displayId != Display.DEFAULT_DISPLAY) return true
        val uiModeType = service.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        uiModeType == Configuration.UI_MODE_TYPE_DESK
    } catch (_: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun isSmallerThanFullscreen(winBounds: Rect): Boolean {
        if (winBounds.isEmpty) return false
        return try {
            val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
            val (screenW, screenH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val max = wm.maximumWindowMetrics.bounds
                max.width() to max.height()
            } else {
                val dm = DisplayMetrics()
                wm.defaultDisplay.getRealMetrics(dm)
                dm.widthPixels to dm.heightPixels
            }
            if (screenW <= 0 || screenH <= 0) return false
            winBounds.width() < screenW * FULLSCREEN_WIDTH_RATIO ||
                winBounds.height() < screenH * FULLSCREEN_HEIGHT_RATIO
        } catch (_: Exception) {
            false
        }
    }

    private fun isTransientSystemPackage(pkg: String): Boolean {
        if (pkg == "com.android.systemui" || pkg == service.packageName) return true
        val now = SystemClock.elapsedRealtime()
        val cached = cachedImePkg
        if (cached != null && now - cachedImeReadAtMs < IME_CACHE_TTL_MS) {
            return pkg == cached
        }
        return try {
            val ime = Settings.Secure.getString(
                service.contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD
            )
            val imePkg = ime?.substringBefore('/')
            cachedImePkg = imePkg.orEmpty()
            cachedImeReadAtMs = now
            !imePkg.isNullOrEmpty() && pkg == imePkg
        } catch (_: Exception) {
            false
        }
    }

    private fun unregisterReceiverLocked() {
        if (receiverMode != RX_NONE) {
            try {
                service.unregisterReceiver(taskEventsReceiver)
            } catch (_: Exception) {
            } finally {
                receiverMode = RX_NONE
            }
        }
    }

    private fun unregisterNetworkLocked() {
        if (networkCallbackRegistered) {
            try {
                val cm = service.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(networkCallback)
            } catch (_: Exception) {
            } finally {
                networkCallbackRegistered = false
            }
        }
    }
}
