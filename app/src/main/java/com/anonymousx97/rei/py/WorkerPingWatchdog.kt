package com.anonymousx97.rei.py

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.anonymousx97.rei.backgroundThreadFactory
import com.anonymousx97.rei.manager.LogBuffer
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Ping watchdog for the `:python` worker process.
 *
 * Pauses timers when the app is paused or the screen is off with no active calls so Doze never
 * triggers false restarts. After [MAX_WATCHDOG_RESTARTS] timeouts inside [WATCHDOG_RESTART_WINDOW_MS],
 * kills the worker and invokes [onExhausted].
 */
internal class WorkerPingWatchdog(
    context: Context,
    private val isActive: () -> Boolean,
    private val isPaused: () -> Boolean,
    private val hasActiveCalls: () -> Boolean,
    private val onRestart: () -> Boolean,
    private val onKill: () -> Unit,
    private val onExhausted: () -> Unit
) {
    companion object {
        private const val WORKER_PING_TIMEOUT_MS = 20_000L
        private const val WATCHDOG_CHECK_INTERVAL_MS = 5_000L
        private const val MAX_WATCHDOG_RESTARTS = 3
        private const val WATCHDOG_RESTART_WINDOW_MS = 60_000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor(backgroundThreadFactory("rei-py-watchdog"))
    private val powerManager by lazy { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }

    @Volatile
    private var lastPingAtMs: Long = 0L

    @Volatile
    private var lastScreenOn: Boolean = true

    @Volatile
    private var restartCount: Int = 0

    @Volatile
    private var lastRestartAtMs: Long = 0L

    @Volatile
    private var scheduled: Boolean = false

    private val checkRunnable = object : Runnable {
        override fun run() {
            scheduled = false
            if (!isActive()) return
            val interactive = try {
                powerManager?.isInteractive != false
            } catch (_: Throwable) {
                true
            }
            val now = SystemClock.elapsedRealtime()
            if (isPaused() || (!interactive && !hasActiveCalls())) {
                lastScreenOn = interactive
                lastPingAtMs = now
                schedule()
                return
            }
            if (!lastScreenOn && interactive) {
                lastScreenOn = true
                lastPingAtMs = now
                schedule()
                return
            }
            lastScreenOn = interactive
            val lastPing = lastPingAtMs
            if (lastPing > 0L && now - lastPing > WORKER_PING_TIMEOUT_MS) {
                handleTimeout(now)
                return
            }
            schedule()
        }
    }

    fun recordPing() {
        lastPingAtMs = SystemClock.elapsedRealtime()
    }

    fun schedule() {
        if (!isActive() || scheduled) return
        scheduled = true
        handler.postDelayed(checkRunnable, WATCHDOG_CHECK_INTERVAL_MS)
    }

    fun stop() {
        scheduled = false
        handler.removeCallbacks(checkRunnable)
    }

    private fun handleTimeout(now: Long) {
        if (now - lastRestartAtMs < WATCHDOG_RESTART_WINDOW_MS) {
            restartCount++
        } else {
            restartCount = 1
        }
        lastRestartAtMs = now
        val attempt = restartCount
        if (attempt > MAX_WATCHDOG_RESTARTS) {
            LogBuffer.log("Python", "watchdog exhausted after $MAX_WATCHDOG_RESTARTS restarts — pausing")
            restartCount = 0
            submit {
                onKill()
                onExhausted()
            }
            return
        }
        LogBuffer.log(
            "Python",
            "watchdog timeout (no ping > ${WORKER_PING_TIMEOUT_MS}ms); restarting ($attempt/$MAX_WATCHDOG_RESTARTS)"
        )
        submit {
            val ok = onRestart()
            if (!ok && attempt >= MAX_WATCHDOG_RESTARTS) {
                onKill()
                onExhausted()
            }
        }
    }

    private fun submit(block: () -> Unit) {
        try {
            executor.execute(block)
        } catch (_: RejectedExecutionException) {
        }
    }
}
