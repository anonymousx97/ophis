package com.anonymousx97.ophis.service.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Looper
import android.view.Display
import androidx.annotation.RequiresApi
import com.anonymousx97.ophis.OphisApp
import com.anonymousx97.ophis.manager.LogBuffer
import com.anonymousx97.ophis.manager.SecurityGuard
import com.anonymousx97.ophis.mem.MemStore
import com.anonymousx97.ophis.module.ModuleRuntime
import com.anonymousx97.ophis.service.ScreenshotCaptureResult
import com.anonymousx97.ophis.service.SnapshotBounds
import com.anonymousx97.ophis.session.SessionManager
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * RAM-first Accessibility screenshot helper (API 30+ display capture, API 34+ window capture
 * with fallback). Never writes temporary image data to `cacheDir` and never runs on main thread.
 */
internal class ScreenshotCapture(
    private val service: AccessibilityService,
    private val isDestroyed: () -> Boolean,
    private val appProvider: () -> OphisApp?,
    private val securityGuardProvider: () -> SecurityGuard?,
    private val moduleRuntimeProvider: () -> ModuleRuntime?,
    private val sessionManagerProvider: () -> SessionManager?
) {
    companion object {
        private const val SCREENSHOT_TIMEOUT_MS = 2_500L
        private const val ERROR_SECURE_WINDOW_CODE = 6
    }

    fun captureToMem(
        bounds: SnapshotBounds?,
        moduleId: String?,
        maxModuleBytes: Long?,
        quality: Int
    ): ScreenshotCaptureResult {
        val securityGuard = securityGuardProvider()
        val app = appProvider()
        if (isDestroyed() || securityGuard == null || app == null) {
            return ScreenshotCaptureResult.Error("service_disconnected")
        }
        if (securityGuard.isPaused()) return ScreenshotCaptureResult.Error("paused")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ScreenshotCaptureResult.Error("unsupported_api")
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return ScreenshotCaptureResult.Error("main_thread")
        }
        val root = try {
            service.rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return ScreenshotCaptureResult.Error("window_unavailable")
        val activePkg: String?
        val winId: Int
        val winRect = Rect()
        try {
            activePkg = root.packageName?.toString()
            winId = try { root.windowId } catch (_: Exception) { -1 }
            root.getBoundsInScreen(winRect)
        } finally {
            root.safeRecycle()
        }
        val moduleRuntime = moduleRuntimeProvider()
        val allowed = if (moduleId != null) {
            moduleRuntime != null && moduleRuntime.isModulePackageAllowed(moduleId, activePkg)
        } else {
            securityGuard.isAllowed(activePkg)
        }
        if (!allowed) return ScreenshotCaptureResult.Error("disallowed")

        val shotPair = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && winId != -1) {
            takeWindowScreenshotApi34(winId)
        } else {
            takeDisplayScreenshotApi30()
        }
        val (screenshot, isWindowCapture, errReason) = shotPair
        if (screenshot == null) {
            return ScreenshotCaptureResult.Error(errReason ?: "failed")
        }

        val buffer = screenshot.hardwareBuffer
        var hwBitmap: Bitmap? = null
        var softBitmap: Bitmap? = null
        var croppedBitmap: Bitmap? = null
        return try {
            hwBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                ?: return ScreenshotCaptureResult.Error("bitmap_failed")
            softBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: return ScreenshotCaptureResult.Error("bitmap_failed")
            val targetBitmap = if (bounds != null) {
                val offsetX = if (isWindowCapture) winRect.left else 0
                val offsetY = if (isWindowCapture) winRect.top else 0
                val left = (bounds.left - offsetX).coerceIn(0, softBitmap.width)
                val top = (bounds.top - offsetY).coerceIn(0, softBitmap.height)
                val right = (bounds.right - offsetX).coerceIn(0, softBitmap.width)
                val bottom = (bounds.bottom - offsetY).coerceIn(0, softBitmap.height)
                if (right <= left || bottom <= top) {
                    return ScreenshotCaptureResult.Error("invalid_bounds")
                }
                Bitmap.createBitmap(softBitmap, left, top, right - left, bottom - top)
                    .also { croppedBitmap = it }
            } else {
                softBitmap
            }
            val jpegOut = ByteArrayOutputStream()
            val compressed = targetBitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(30, 95), jpegOut)
            if (!compressed) return ScreenshotCaptureResult.Error("compress_failed")
            val bytes = jpegOut.toByteArray()
            val extModule = moduleId?.let { sessionManagerProvider()?.modulePayloadBytes(it) } ?: 0L
            val memId = app.memStore.put(
                bytes = bytes,
                mimeType = "image/jpeg",
                displayName = "screenshot.jpg",
                moduleId = moduleId,
                ttlMs = MemStore.DEFAULT_TTL_MS,
                maxModuleBytes = maxModuleBytes,
                maxGlobalBytes = app.ramPolicy.getMaxRamBytes(),
                currentExternalGlobalBytes = app.currentNonMemRamBytes(),
                currentExternalModuleBytes = extModule
            ) ?: return ScreenshotCaptureResult.Error("quota_exceeded")
            ScreenshotCaptureResult.Success(
                memId = memId,
                width = targetBitmap.width,
                height = targetBitmap.height,
                sizeBytes = bytes.size
            )
        } catch (e: Exception) {
            LogBuffer.log("Screenshot", "exc=${e.javaClass.simpleName}")
            ScreenshotCaptureResult.Error("failed")
        } finally {
            if (croppedBitmap != null && croppedBitmap !== softBitmap) {
                croppedBitmap.recycle()
            }
            softBitmap?.recycle()
            hwBitmap?.recycle()
            try {
                buffer.close()
            } catch (_: Exception) {
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun takeDisplayScreenshotApi30(): Triple<ScreenshotResult?, Boolean, String?> {
        val resultRef = AtomicReference<ScreenshotResult?>(null)
        val errRef = AtomicReference<String?>(null)
        val timedOut = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        try {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                service.mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        resultRef.set(screenshot)
                        if (timedOut.get() || isDestroyed()) {
                            try {
                                resultRef.getAndSet(null)?.hardwareBuffer?.close()
                            } catch (_: Exception) {
                            }
                        }
                        latch.countDown()
                    }

                    override fun onFailure(errorCode: Int) {
                        errRef.set(if (errorCode == ERROR_SECURE_WINDOW_CODE) "secure" else "failed_$errorCode")
                        latch.countDown()
                    }
                }
            )
        } catch (_: Exception) {
            return Triple(null, false, "failed")
        }
        return awaitScreenshotLatch(latch, resultRef, errRef, timedOut, isWindowCapture = false)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun takeWindowScreenshotApi34(windowId: Int): Triple<ScreenshotResult?, Boolean, String?> {
        val resultRef = AtomicReference<ScreenshotResult?>(null)
        val errRef = AtomicReference<String?>(null)
        val timedOut = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        try {
            service.takeScreenshotOfWindow(
                windowId,
                service.mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        resultRef.set(screenshot)
                        if (timedOut.get() || isDestroyed()) {
                            try {
                                resultRef.getAndSet(null)?.hardwareBuffer?.close()
                            } catch (_: Exception) {
                            }
                        }
                        latch.countDown()
                    }

                    override fun onFailure(errorCode: Int) {
                        errRef.set(
                            if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) "secure"
                            else "failed_$errorCode"
                        )
                        latch.countDown()
                    }
                }
            )
        } catch (_: Exception) {
            return Triple(null, true, "failed")
        }
        val res = awaitScreenshotLatch(latch, resultRef, errRef, timedOut, isWindowCapture = true)
        return if (res.first == null && res.third != "secure" && res.third != "timeout") {
            takeDisplayScreenshotApi30()
        } else {
            res
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun awaitScreenshotLatch(
        latch: CountDownLatch,
        resultRef: AtomicReference<ScreenshotResult?>,
        errRef: AtomicReference<String?>,
        timedOut: AtomicBoolean,
        isWindowCapture: Boolean
    ): Triple<ScreenshotResult?, Boolean, String?> {
        val finished = try {
            latch.await(SCREENSHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            timedOut.set(true)
            try {
                resultRef.getAndSet(null)?.hardwareBuffer?.close()
            } catch (_: Exception) {
            }
            Thread.currentThread().interrupt()
            return Triple(null, isWindowCapture, "interrupted")
        }
        if (!finished) {
            timedOut.set(true)
            try {
                resultRef.getAndSet(null)?.hardwareBuffer?.close()
            } catch (_: Exception) {
            }
            return Triple(null, isWindowCapture, "timeout")
        }
        return Triple(resultRef.getAndSet(null), isWindowCapture, errRef.get())
    }
}
