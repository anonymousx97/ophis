package com.anonymousx97.ophis.service.ime

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Handler
import android.provider.Settings
import android.text.InputType
import android.view.inputmethod.InputMethodManager
import com.anonymousx97.ophis.manager.LogBuffer
import com.anonymousx97.ophis.manager.SecurityGuard
import com.anonymousx97.ophis.service.MediaImeService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared IME utilities and guarded `SoftKeyboardController.switchToInputMethod()` swap runner
 * reused by both [Sticker] (`commitContent`) and [Dialog] (confirmation panel).
 */
internal object ImeCommon {

    const val PREF_PENDING_IME_RESTORE = "pending_ime_restore"

    fun ourImeId(context: Context): String =
        ComponentName(context.applicationContext, MediaImeService::class.java).flattenToShortString()

    fun isImeEnabled(context: Context): Boolean = try {
        val imm = context.applicationContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            ?: return false
        val targetPkg = context.applicationContext.packageName
        val targetCls = MediaImeService::class.java.name
        imm.enabledInputMethodList.any { info ->
            info.packageName == targetPkg && info.serviceName == targetCls
        }
    } catch (_: Exception) {
        false
    }

    fun currentDefaultImeId(context: Context): String? = try {
        Settings.Secure.getString(
            context.applicationContext.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD
        )?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    fun savePendingImeRestore(context: Context, previousImeId: String) {
        try {
            context.applicationContext
                .getSharedPreferences(SecurityGuard.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_PENDING_IME_RESTORE, previousImeId)
                .apply()
        } catch (_: Exception) {
        }
    }

    fun readPendingImeRestore(context: Context): String? = try {
        context.applicationContext
            .getSharedPreferences(SecurityGuard.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_PENDING_IME_RESTORE, null)
            ?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    fun clearPendingImeRestore(context: Context) {
        try {
            context.applicationContext
                .getSharedPreferences(SecurityGuard.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(PREF_PENDING_IME_RESTORE)
                .apply()
        } catch (_: Exception) {
        }
    }

    fun isSameIme(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val ca = ComponentName.unflattenFromString(a)
        val cb = ComponentName.unflattenFromString(b)
        return if (ca != null && cb != null) ca == cb else a == b
    }

    fun isPasswordInputType(inputType: Int): Boolean {
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return (klass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            )) || (klass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    fun switchImeCompat(
        service: AccessibilityService,
        targetImeId: String,
        clearPending: Boolean
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val ok = try {
            service.softKeyboardController.switchToInputMethod(targetImeId)
        } catch (e: Exception) {
            LogBuffer.log("IME", "switch exc=${e.javaClass.simpleName}")
            false
        }
        if (clearPending && ok) {
            clearPendingImeRestore(service)
        }
        return ok
    }

    /**
     * Runs a serialized, recovery-safe swap to [MediaImeService] and guarantees reversion strictly
     * back to the user's previous IME. Returns `false` if the swap could not start.
     */
    fun runGuardedSwap(
        service: AccessibilityService,
        handler: Handler,
        swapLock: Any,
        onActiveImeChanged: (String?) -> Unit,
        timeoutMs: Long,
        tag: String,
        onBeforeSwitch: (previousIme: String, latch: CountDownLatch) -> Unit,
        onCleanup: () -> Unit
    ): Boolean {
        val ourIme = ourImeId(service)
        synchronized(swapLock) {
            val previousIme = currentDefaultImeId(service) ?: return false
            if (isSameIme(previousIme, ourIme)) return false

            val latch = CountDownLatch(1)
            onActiveImeChanged(previousIme)
            savePendingImeRestore(service, previousIme)
            onBeforeSwitch(previousIme, latch)

            val switched = AtomicBoolean(false)
            val switchLatch = CountDownLatch(1)
            handler.post {
                try {
                    switched.set(switchImeCompat(service, ourIme, clearPending = false))
                } finally {
                    switchLatch.countDown()
                }
            }
            val switchDone = try {
                switchLatch.await(1_000L, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            if (!switchDone || !switched.get()) {
                onCleanup()
                onActiveImeChanged(null)
                clearPendingImeRestore(service)
                return false
            }

            try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                onCleanup()
                onActiveImeChanged(null)
                val revertLatch = CountDownLatch(1)
                handler.post {
                    try {
                        val reverted = switchImeCompat(service, previousIme, clearPending = true)
                        LogBuffer.log("IME", "$tag reverted ok=$reverted")
                    } finally {
                        revertLatch.countDown()
                    }
                }
                try {
                    revertLatch.await(1_000L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            return true
        }
    }
}
