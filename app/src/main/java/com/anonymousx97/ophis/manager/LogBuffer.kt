package com.anonymousx97.ophis.manager

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Process-local 500-line RAM ring buffer for diagnostic metadata (never user text,
 * transcripts, keys, screenshots, or tokens).
 */
object LogBuffer {
    const val MAX_LINES = 500
    private const val MAX_STACK_FRAMES = 12

    private val lock = Any()
    private val lines = ArrayDeque<String>(MAX_LINES)
    private val timestampFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var totalChars = 0L
    private var mutationVersion = 0L

    fun log(tag: String, message: String) {
        synchronized(lock) {
            appendLocked("${timestampFormat.format(Date())} [$tag] $message")
        }
    }

    fun logError(tag: String, message: String, error: Throwable) {
        synchronized(lock) {
            val header = "${timestampFormat.format(Date())} [$tag] ERROR $message: ${error.javaClass.name}: ${error.message.orEmpty()}"
            appendLocked(header)
            val frames = error.stackTrace
            val count = minOf(frames.size, MAX_STACK_FRAMES)
            for (i in 0 until count) {
                appendLocked("    at ${frames[i]}")
            }
            if (frames.size > count) {
                appendLocked("    ... ${frames.size - count} more")
            }
            var cause = error.cause
            var depth = 0
            while (cause != null && depth < 3) {
                appendLocked("  Caused by: ${cause.javaClass.name}: ${cause.message.orEmpty()}")
                val causeFrames = cause.stackTrace
                val causeCount = minOf(causeFrames.size, 6)
                for (i in 0 until causeCount) {
                    appendLocked("    at ${causeFrames[i]}")
                }
                cause = cause.cause
                depth++
            }
        }
    }

    fun dump(): String = synchronized(lock) {
        lines.joinToString("\n")
    }

    fun size(): Int = synchronized(lock) {
        lines.size
    }

    fun estimatedBytes(): Long = synchronized(lock) {
        totalChars * 2L
    }

    fun version(): Long = synchronized(lock) {
        mutationVersion
    }

    fun clear() = synchronized(lock) {
        lines.clear()
        totalChars = 0L
        mutationVersion++
    }

    private fun appendLocked(line: String) {
        if (lines.size >= MAX_LINES) {
            val removed = lines.removeFirst()
            totalChars = (totalChars - removed.length).coerceAtLeast(0L)
        }
        lines.addLast(line)
        totalChars += line.length
        mutationVersion++
    }
}
