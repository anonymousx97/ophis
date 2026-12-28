package com.anonymousx97.ophis.service

import com.anonymousx97.ophis.manager.DumpBuffer
import com.anonymousx97.ophis.manager.SecurityGuard
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference

internal sealed class ScreenshotCaptureResult {
    data class Success(
        val memId: String,
        val width: Int,
        val height: Int,
        val sizeBytes: Int
    ) : ScreenshotCaptureResult()

    data class Error(val reason: String) : ScreenshotCaptureResult()
}

internal interface ServiceBridgeBackend {
    fun provideRoot(): SnapshotNode?
    fun runGlobalAction(actionId: Int): Boolean
    fun isActiveWindowAllowed(expectedPackage: String?): Boolean
    fun isGestureAllowed(): Boolean
    fun runGesture(spec: GestureSpec, shouldAbort: () -> Boolean): Boolean
    fun dumpCurrentScreen(): Pair<Boolean, Int>
    fun requestNotificationDump(): Boolean
    fun captureScreenshotToMem(
        bounds: SnapshotBounds?,
        moduleId: String?,
        maxModuleBytes: Long?,
        quality: Int = 80
    ): ScreenshotCaptureResult
}

/**
 * Process-local holder exposing the live [AssistantService] bridge to the Console REPL,
 * Dev Mode loopback server, and `"Dump Screen"` notification action.
 *
 * Always fails closed when the service is disconnected or [SecurityGuard.isPaused] is true.
 */
internal class ServiceBridgeHolder(private val securityGuard: SecurityGuard) {
    private val backendRef = AtomicReference<ServiceBridgeBackend?>(null)

    val screenBridge: ScreenBridge = ScreenBridge(
        rootProvider = {
            if (securityGuard.isPaused()) null else backendRef.get()?.provideRoot()
        },
        globalActionRunner = { actionId ->
            if (securityGuard.isPaused()) false else backendRef.get()?.runGlobalAction(actionId) ?: false
        },
        isPaused = { securityGuard.isPaused() || backendRef.get() == null },
        packageAllowed = { pkg -> !securityGuard.isPaused() && securityGuard.isAllowed(pkg) },
        activeWindowAllowed = { expected ->
            !securityGuard.isPaused() && (backendRef.get()?.isActiveWindowAllowed(expected) ?: false)
        },
        gestureAllowed = {
            !securityGuard.isPaused() && (backendRef.get()?.isGestureAllowed() ?: false)
        },
        gestureRunner = { spec, shouldAbort ->
            if (securityGuard.isPaused()) false else backendRef.get()?.runGesture(spec, shouldAbort) ?: false
        }
    )

    fun attach(backend: ServiceBridgeBackend) {
        backendRef.set(backend)
    }

    fun detach(backend: ServiceBridgeBackend, asyncExecutor: Executor? = null) {
        if (backendRef.compareAndSet(backend, null)) {
            if (asyncExecutor != null) asyncExecutor.execute { screenBridge.clear() }
            else screenBridge.clear()
        }
    }

    fun isConnected(): Boolean = backendRef.get() != null

    fun clear() {
        screenBridge.clear()
    }

    fun dumpNow(): Pair<Boolean, Int> {
        if (securityGuard.isPaused()) return false to 0
        return backendRef.get()?.dumpCurrentScreen() ?: (false to 0)
    }

    fun dumpAndRead(): Triple<Boolean, Int, String> {
        val (ok, count) = dumpNow()
        return Triple(ok, count, if (ok) DumpBuffer.dump() else "")
    }

    fun requestNotificationDump(): Boolean {
        if (securityGuard.isPaused()) return false
        return backendRef.get()?.requestNotificationDump() ?: false
    }

    fun captureScreenshotToMem(
        bounds: SnapshotBounds?,
        moduleId: String?,
        maxModuleBytes: Long?,
        quality: Int = 80
    ): ScreenshotCaptureResult {
        if (securityGuard.isPaused()) return ScreenshotCaptureResult.Error("paused")
        val backend = backendRef.get() ?: return ScreenshotCaptureResult.Error("service_disconnected")
        return backend.captureScreenshotToMem(bounds, moduleId, maxModuleBytes, quality)
    }
}
