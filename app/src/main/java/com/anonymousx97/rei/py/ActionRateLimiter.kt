package com.anonymousx97.rei.py

import android.os.SystemClock

/**
 * Per-module sliding-window rate limiter guarding accessibility actions (`nodeAction`,
 * `globalAction`, `gesture`) against runaway plugin loops.
 */
internal class ActionRateLimiter(
    private val maxActions: Int = DEFAULT_MAX_ACTIONS_PER_MIN,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() }
) {
    companion object {
        const val DEFAULT_MAX_ACTIONS_PER_MIN = 30
        const val DEFAULT_WINDOW_MS = 60_000L
    }

    private val lock = Any()
    private val buckets = HashMap<String, ArrayDeque<Long>>()

    /**
     * Returns `true` if the action is allowed, or `false` if [moduleId] exceeded the effective
     * limit (`limitOverride ?: maxActions`; `0` means unlimited).
     */
    fun allow(moduleId: String?, limitOverride: Int? = null): Boolean {
        val effectiveLimit = limitOverride ?: maxActions
        if (effectiveLimit <= 0) return true
        val key = moduleId?.takeIf { it.isNotBlank() } ?: "default"
        val now = clockMs()
        val cutoff = now - windowMs
        synchronized(lock) {
            val deque = buckets.getOrPut(key) { ArrayDeque() }
            while (deque.isNotEmpty() && deque.first() <= cutoff) {
                deque.removeFirst()
            }
            if (deque.size >= effectiveLimit) return false
            deque.addLast(now)
            return true
        }
    }

    fun clear(moduleId: String? = null) {
        synchronized(lock) {
            if (moduleId == null) buckets.clear() else buckets.remove(moduleId)
        }
    }
}
