package com.anonymousx97.ophis.service.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import com.anonymousx97.ophis.service.GestureSpec
import com.anonymousx97.ophis.service.ScreenBridge
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object GestureDispatcher {
    private const val GESTURE_WAIT_SLICE_MS = 25L

    fun dispatch(
        service: AccessibilityService,
        handler: Handler,
        spec: GestureSpec,
        isDestroyed: () -> Boolean,
        shouldAbort: () -> Boolean
    ): Boolean {
        if (isDestroyed()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        // Never block the main looper waiting for GestureResultCallback delivered on it.
        if (Looper.myLooper() == Looper.getMainLooper()) return false
        return dispatchApi24(service, handler, spec, isDestroyed, shouldAbort)
    }

    @RequiresApi(Build.VERSION_CODES.N)
    private fun dispatchApi24(
        service: AccessibilityService,
        handler: Handler,
        spec: GestureSpec,
        isDestroyed: () -> Boolean,
        shouldAbort: () -> Boolean
    ): Boolean {
        if (spec.strokes.size > GestureDescription.getMaxStrokeCount()) return false
        if (spec.durationMs > GestureDescription.getMaxGestureDuration()) return false
        val description = try {
            val builder = GestureDescription.Builder()
            for (stroke in spec.strokes) {
                val path = Path().apply {
                    val first = stroke.points[0]
                    moveTo(first.x, first.y)
                    if (stroke.points.size == 1) {
                        lineTo(first.x, first.y)
                    } else {
                        for (i in 1 until stroke.points.size) {
                            val pt = stroke.points[i]
                            lineTo(pt.x, pt.y)
                        }
                    }
                }
                builder.addStroke(GestureDescription.StrokeDescription(path, 0L, spec.durationMs))
            }
            builder.build()
        } catch (_: Exception) {
            return false
        }

        val completed = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        val posted = handler.post {
            if (isDestroyed() || shouldAbort()) {
                latch.countDown()
                return@post
            }
            try {
                val accepted = service.dispatchGesture(
                    description,
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            completed.set(true)
                            latch.countDown()
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            completed.set(false)
                            latch.countDown()
                        }
                    },
                    handler
                )
                if (!accepted) latch.countDown()
            } catch (_: Exception) {
                latch.countDown()
            }
        }
        if (!posted) return false

        val deadlineNanos = System.nanoTime() +
            (spec.durationMs + ScreenBridge.GESTURE_CALLBACK_GRACE_MS) * 1_000_000L
        while (true) {
            if (isDestroyed() || shouldAbort()) return false
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0L) return false
            val remainingMs = (remainingNanos + 999_999L) / 1_000_000L
            val sliceMs = minOf(remainingMs, GESTURE_WAIT_SLICE_MS)
            val finished = try {
                latch.await(sliceMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
            if (finished) return completed.get()
        }
    }
}
