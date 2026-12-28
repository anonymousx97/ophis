package com.anonymousx97.ophis.mem

import com.anonymousx97.ophis.manager.LogBuffer
import java.util.concurrent.CopyOnWriteArrayList

internal data class BotEvent(
    val type: String,
    val memId: String,
    val mimeType: String,
    val displayName: String,
    val sizeBytes: Long,
    val timestampMs: Long,
    val contentUri: String? = null
)

/**
 * Tiny RAM-only ring buffer and listener bus for incoming media share events.
 * Logs metadata only (never raw media bytes or personal text).
 */
internal object BotEventBus {
    const val MAX_EVENTS = 50
    const val EVENT_SHARE_RECEIVED = "share_received"

    private val lock = Any()
    private val events = ArrayDeque<BotEvent>(MAX_EVENTS)
    private val listeners = CopyOnWriteArrayList<(BotEvent) -> Unit>()

    fun emit(event: BotEvent) {
        synchronized(lock) {
            if (events.size >= MAX_EVENTS) {
                events.removeFirst()
            }
            events.addLast(event)
        }
        LogBuffer.log(
            "Event",
            "type=${event.type} mime=${event.mimeType} size=${event.sizeBytes}"
        )
        for (listener in listeners) {
            try {
                listener(event)
            } catch (_: Exception) {
            }
        }
    }

    fun recent(): List<BotEvent> = synchronized(lock) {
        events.toList()
    }

    fun clear() = synchronized(lock) {
        events.clear()
    }

    fun addListener(listener: (BotEvent) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (BotEvent) -> Unit) {
        listeners.remove(listener)
    }
}
