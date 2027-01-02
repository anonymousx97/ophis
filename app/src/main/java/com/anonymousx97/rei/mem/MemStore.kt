package com.anonymousx97.rei.mem

import android.content.Context
import android.net.Uri
import java.util.UUID

internal data class MemEntry(
    val id: String,
    val bytes: ByteArray,
    val mimeType: String,
    val displayName: String,
    val moduleId: String?,
    val createdAtMs: Long,
    val expiresAtMs: Long
) {
    val sizeBytes: Long get() = bytes.size.toLong()
}

internal data class MemEntryMeta(
    val id: String,
    val mimeType: String,
    val displayName: String,
    val moduleId: String?,
    val sizeBytes: Long,
    val createdAtMs: Long,
    val expiresAtMs: Long
)

/**
 * RAM-only byte store keyed by opaque `mem_id` handles with size caps, global/per-module
 * quota enforcement, and 30–60 s TTL. Never touches `cacheDir` or disk.
 *
 * Entries are intentionally kept on read so [InMemoryFileProvider] can satisfy multiple reads
 * (e.g. metadata query + stream open) until TTL expiry or explicit removal.
 */
internal class MemStore(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    companion object {
        const val MIN_TTL_MS = 30_000L
        const val DEFAULT_TTL_MS = 60_000L
        const val MAX_TTL_MS = 60_000L
        const val MAX_ITEM_BYTES = 16 * 1024 * 1024
        const val MAX_ITEMS = 32
        private val ID_REGEX = Regex("^[A-Za-z0-9._-]{1,64}$")

        fun isValidId(id: String): Boolean = ID_REGEX.matches(id) && !id.contains("..")

        fun contentUriFor(context: Context, memId: String): Uri =
            Uri.parse("content://${context.packageName}.mem/$memId")
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, MemEntry>()
    private var totalStoredBytes = 0L

    fun put(
        bytes: ByteArray,
        mimeType: String,
        displayName: String,
        moduleId: String? = null,
        ttlMs: Long = DEFAULT_TTL_MS,
        maxModuleBytes: Long? = null,
        maxGlobalBytes: Long? = null,
        currentExternalGlobalBytes: Long = 0L,
        currentExternalModuleBytes: Long = 0L
    ): String? {
        if (bytes.isEmpty() || bytes.size > MAX_ITEM_BYTES) return null
        val size = bytes.size.toLong()
        val safeMime = mimeType.trim().ifEmpty { "application/octet-stream" }.take(128)
        val safeName = sanitizeDisplayName(displayName)
        val safeTtl = ttlMs.coerceIn(MIN_TTL_MS, MAX_TTL_MS)

        synchronized(lock) {
            val now = clockMs()
            sweepExpiredLocked(now)

            if (maxGlobalBytes != null && size > maxGlobalBytes) return null
            if (moduleId != null && maxModuleBytes != null && size > maxModuleBytes) return null

            if (moduleId != null && maxModuleBytes != null) {
                val it = entries.entries.iterator()
                while (it.hasNext() && moduleBytesLocked(moduleId) + currentExternalModuleBytes + size > maxModuleBytes) {
                    val candidate = it.next().value
                    if (candidate.moduleId == moduleId) {
                        totalStoredBytes = (totalStoredBytes - candidate.sizeBytes).coerceAtLeast(0L)
                        it.remove()
                    }
                }
                if (moduleBytesLocked(moduleId) + currentExternalModuleBytes + size > maxModuleBytes) {
                    return null
                }
            }

            if (maxGlobalBytes != null) {
                val it = entries.entries.iterator()
                while (it.hasNext() && totalStoredBytes + currentExternalGlobalBytes + size > maxGlobalBytes) {
                    val candidate = it.next().value
                    totalStoredBytes = (totalStoredBytes - candidate.sizeBytes).coerceAtLeast(0L)
                    it.remove()
                }
                if (totalStoredBytes + currentExternalGlobalBytes + size > maxGlobalBytes) {
                    return null
                }
            }

            val countIt = entries.entries.iterator()
            while (countIt.hasNext() && entries.size >= MAX_ITEMS) {
                val candidate = countIt.next().value
                totalStoredBytes = (totalStoredBytes - candidate.sizeBytes).coerceAtLeast(0L)
                countIt.remove()
            }

            val id = idGenerator()
            if (!isValidId(id)) return null
            entries.remove(id)?.let { old ->
                totalStoredBytes = (totalStoredBytes - old.sizeBytes).coerceAtLeast(0L)
            }
            entries[id] = MemEntry(
                id = id,
                bytes = bytes,
                mimeType = safeMime,
                displayName = safeName,
                moduleId = moduleId,
                createdAtMs = now,
                expiresAtMs = now + safeTtl
            )
            totalStoredBytes += size
            return id
        }
    }

    fun get(id: String): MemEntry? {
        if (!isValidId(id)) return null
        return synchronized(lock) {
            sweepExpiredLocked(clockMs())
            entries[id]
        }
    }

    fun getMeta(id: String): MemEntryMeta? = get(id)?.toMeta()

    fun listMeta(): List<MemEntryMeta> = synchronized(lock) {
        sweepExpiredLocked(clockMs())
        entries.values.map { it.toMeta() }
    }

    fun remove(id: String): Boolean {
        if (!isValidId(id)) return false
        return synchronized(lock) {
            val removed = entries.remove(id) ?: return@synchronized false
            totalStoredBytes = (totalStoredBytes - removed.sizeBytes).coerceAtLeast(0L)
            true
        }
    }

    fun clear(): Int = synchronized(lock) {
        val count = entries.size
        entries.clear()
        totalStoredBytes = 0L
        count
    }

    fun clearModule(moduleId: String): Int = synchronized(lock) {
        var removed = 0
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next().value
            if (entry.moduleId == moduleId) {
                totalStoredBytes = (totalStoredBytes - entry.sizeBytes).coerceAtLeast(0L)
                it.remove()
                removed++
            }
        }
        removed
    }

    fun sweepExpired(): Int = synchronized(lock) {
        sweepExpiredLocked(clockMs())
    }

    fun trimToBytes(targetMaxBytes: Long): Int = synchronized(lock) {
        sweepExpiredLocked(clockMs())
        var evicted = 0
        val cap = targetMaxBytes.coerceAtLeast(0L)
        val it = entries.entries.iterator()
        while (it.hasNext() && totalStoredBytes > cap) {
            val entry = it.next().value
            totalStoredBytes = (totalStoredBytes - entry.sizeBytes).coerceAtLeast(0L)
            it.remove()
            evicted++
        }
        evicted
    }

    fun totalBytes(): Long = synchronized(lock) {
        sweepExpiredLocked(clockMs())
        totalStoredBytes
    }

    fun moduleBytes(moduleId: String): Long = synchronized(lock) {
        sweepExpiredLocked(clockMs())
        moduleBytesLocked(moduleId)
    }

    fun breakdownByModule(): Map<String, Long> = synchronized(lock) {
        sweepExpiredLocked(clockMs())
        val totals = HashMap<String, Long>()
        for (entry in entries.values) {
            val key = entry.moduleId?.takeIf { it.isNotBlank() } ?: "unscoped"
            totals[key] = (totals[key] ?: 0L) + entry.sizeBytes
        }
        totals.entries
            .sortedByDescending { it.value }
            .associate { it.key to it.value }
    }

    fun count(): Int = synchronized(lock) {
        sweepExpiredLocked(clockMs())
        entries.size
    }

    private fun sweepExpiredLocked(nowMs: Long): Int {
        var removed = 0
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next().value
            if (nowMs >= entry.expiresAtMs) {
                totalStoredBytes = (totalStoredBytes - entry.sizeBytes).coerceAtLeast(0L)
                it.remove()
                removed++
            }
        }
        return removed
    }

    private fun moduleBytesLocked(moduleId: String): Long {
        var sum = 0L
        for (entry in entries.values) {
            if (entry.moduleId == moduleId) sum += entry.sizeBytes
        }
        return sum
    }

    private fun MemEntry.toMeta(): MemEntryMeta = MemEntryMeta(
        id = id,
        mimeType = mimeType,
        displayName = displayName,
        moduleId = moduleId,
        sizeBytes = sizeBytes,
        createdAtMs = createdAtMs,
        expiresAtMs = expiresAtMs
    )

    private fun sanitizeDisplayName(raw: String): String {
        val cleaned = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace("\u0000", "")
            .trim()
        return cleaned.ifEmpty { "item.bin" }.take(120)
    }
}
