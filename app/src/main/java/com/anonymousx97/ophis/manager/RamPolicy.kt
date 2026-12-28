package com.anonymousx97.ophis.manager

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences

/**
 * Configurable RAM quota and size-based TTL policy (strictly RAM-only, no disk flush).
 *
 * All reads are guarded against corrupted preferences and clamped safely against
 * [ActivityManager.getMemoryClass].
 */
class RamPolicy(
    private val prefs: SharedPreferences,
    memoryClassMb: Int
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(SecurityGuard.PREFS_NAME, Context.MODE_PRIVATE),
        readMemoryClassMb(context.applicationContext)
    )

    companion object {
        const val PREF_MAX_RAM_MB = "ram_max_mb"
        const val PREF_LARGE_THRESHOLD_MB = "ram_large_threshold_mb"
        const val PREF_CLEAR_ON_LOCK = "ram_clear_on_lock"

        const val MIN_MAX_RAM_MB = 8
        const val DEFAULT_MAX_RAM_MB = 48
        const val MIN_LARGE_THRESHOLD_MB = 1
        const val DEFAULT_LARGE_THRESHOLD_MB = 5
        const val LARGE_DATA_TTL_MS = 10L * 60L * 1_000L
        const val SMALL_ITEM_MAX_COUNT = 50
        const val BYTES_PER_MB = 1024L * 1024L

        fun safeCeilingMb(memoryClassMb: Int): Int =
            (memoryClassMb / 2).coerceAtLeast(MIN_MAX_RAM_MB)

        fun defaultMaxRamMb(memoryClassMb: Int): Int {
            val ceiling = safeCeilingMb(memoryClassMb)
            return DEFAULT_MAX_RAM_MB.coerceIn(MIN_MAX_RAM_MB, ceiling)
        }

        private fun readMemoryClassMb(context: Context): Int = try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.memoryClass?.takeIf { it > 0 } ?: 128
        } catch (_: Exception) {
            128
        }

        fun estimateStringBytes(text: String): Long = text.length.toLong() * 2L
    }

    val safeCeilingMb: Int = Companion.safeCeilingMb(memoryClassMb)

    fun getMaxRamMb(): Int = try {
        val raw = prefs.getInt(PREF_MAX_RAM_MB, DEFAULT_MAX_RAM_MB.coerceAtMost(safeCeilingMb))
        raw.coerceIn(MIN_MAX_RAM_MB, safeCeilingMb)
    } catch (_: Exception) {
        MIN_MAX_RAM_MB
    }

    fun getMaxRamBytes(): Long = getMaxRamMb().toLong() * BYTES_PER_MB

    @Synchronized
    fun setMaxRamMb(mb: Int) {
        val clamped = mb.coerceIn(MIN_MAX_RAM_MB, safeCeilingMb)
        prefs.edit().putInt(PREF_MAX_RAM_MB, clamped).apply()
    }

    fun getLargeThresholdMb(): Int {
        val maxMb = getMaxRamMb()
        return try {
            prefs.getInt(PREF_LARGE_THRESHOLD_MB, DEFAULT_LARGE_THRESHOLD_MB.coerceAtMost(maxMb))
                .coerceIn(MIN_LARGE_THRESHOLD_MB, maxMb)
        } catch (_: Exception) {
            MIN_LARGE_THRESHOLD_MB
        }
    }

    fun getLargeThresholdBytes(): Long = getLargeThresholdMb().toLong() * BYTES_PER_MB

    @Synchronized
    fun setLargeThresholdMb(mb: Int) {
        val clamped = mb.coerceIn(MIN_LARGE_THRESHOLD_MB, getMaxRamMb())
        prefs.edit().putInt(PREF_LARGE_THRESHOLD_MB, clamped).apply()
    }

    fun isClearOnLockEnabled(): Boolean = try {
        prefs.getBoolean(PREF_CLEAR_ON_LOCK, false)
    } catch (_: Exception) {
        false
    }

    @Synchronized
    fun setClearOnLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_CLEAR_ON_LOCK, enabled).apply()
    }

    fun isLargePayload(byteSize: Long): Boolean = byteSize > getLargeThresholdBytes()
}
