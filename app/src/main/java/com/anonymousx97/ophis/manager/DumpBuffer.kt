package com.anonymousx97.ophis.manager

import com.anonymousx97.ophis.service.ScreenSnapshot
import com.anonymousx97.ophis.service.SnapshotEntry
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class DumpRecord(
    val id: Long,
    val timestamp: String,
    val packageName: String,
    val nodeCount: Int,
    val truncated: Boolean,
    val content: String
)

/**
 * Process-local 500-line RAM ring buffer for `.dump` compact JSON snapshots, also grouped into
 * browsable [DumpRecord] entries by app and timestamp for the Console → Dumps tab.
 * Kept separate from [LogBuffer] so diagnostic logs never contain screen text.
 */
internal object DumpBuffer {
    const val MAX_LINES = 500
    const val MAX_RECORDS = 20
    const val MAX_TEXT_CHARS = 512

    private val lock = Any()
    private val lines = ArrayDeque<String>(MAX_LINES)
    private val records = ArrayDeque<DumpRecord>(MAX_RECORDS)
    private val timestampFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var totalChars = 0L
    private var nextRecordId = 1L
    private var versionCounter = 0L

    fun version(): Long = synchronized(lock) { versionCounter }

    fun appendSnapshot(snapshot: ScreenSnapshot) {
        val entries = snapshot.nodes ?: buildList {
            fun flatten(entry: SnapshotEntry) {
                add(entry)
                for (child in entry.children) flatten(child)
            }
            snapshot.root?.let(::flatten)
        }
        val rootPkg = snapshot.packageName
        val ts = timestampFormat.format(Date())
        synchronized(lock) {
            val header = JSONObject().apply {
                put("type", "dump")
                put("ts", ts)
                if (!rootPkg.isNullOrEmpty()) put("pkg", rootPkg)
                put("count", snapshot.count)
                if (snapshot.truncated) put("truncated", true)
            }.toString()
            val encodedLines = ArrayList<String>(entries.size + 1)
            encodedLines.add(header)
            appendLocked(header)
            for (entry in entries) {
                val line = encodeEntry(entry, rootPkg).toString()
                encodedLines.add(line)
                appendLocked(line)
            }
            if (records.size >= MAX_RECORDS) {
                records.removeFirst()
            }
            records.addLast(
                DumpRecord(
                    id = nextRecordId++,
                    timestamp = ts,
                    packageName = rootPkg?.ifBlank { "unknown" } ?: "unknown",
                    nodeCount = snapshot.count,
                    truncated = snapshot.truncated,
                    content = encodedLines.joinToString("\n")
                )
            )
            versionCounter++
        }
    }

    fun listRecords(): List<DumpRecord> = synchronized(lock) {
        records.toList().reversed()
    }

    fun deleteRecord(id: Long): Boolean = synchronized(lock) {
        val removed = records.removeAll { it.id == id }
        if (removed) {
            lines.clear()
            totalChars = 0L
            for (rec in records) {
                for (ln in rec.content.split('\n')) {
                    appendLocked(ln)
                }
            }
            versionCounter++
        }
        removed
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

    fun clear() = synchronized(lock) {
        lines.clear()
        records.clear()
        totalChars = 0L
        versionCounter++
    }

    private fun appendLocked(line: String) {
        if (lines.size >= MAX_LINES) {
            val removed = lines.removeFirst()
            totalChars = (totalChars - removed.length).coerceAtLeast(0L)
        }
        lines.addLast(line)
        totalChars += line.length
    }

    private fun encodeEntry(entry: SnapshotEntry, rootPkg: String?): JSONObject {
        val obj = JSONObject()
        entry.ref?.let { obj.put("ref", it) }
        obj.put("d", entry.depth)
        entry.parentRef?.let { obj.put("p", it) }
        entry.viewId?.let { obj.put("id", it) }
        entry.className?.let { obj.put("cls", it) }
        if (!entry.packageName.isNullOrEmpty() && entry.packageName != rootPkg) {
            obj.put("pkg", entry.packageName)
        }
        entry.text?.let { obj.put("text", capText(it)) }
        entry.contentDesc?.let { obj.put("desc", capText(it)) }
        entry.hintText?.let { obj.put("hint", capText(it)) }
        val b = entry.bounds
        obj.put("b", JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom))
        if (entry.actions.isNotEmpty()) {
            val actions = JSONArray()
            for (actionId in entry.actions) actions.put(actionId)
            obj.put("a", actions)
        }
        val flags = JSONArray()
        if (entry.isClickable) flags.put("click")
        if (entry.isLongClickable) flags.put("long")
        if (entry.isEditable) flags.put("edit")
        if (entry.isScrollable) flags.put("scroll")
        if (entry.isFocusable) flags.put("focusable")
        if (entry.isFocused) flags.put("focused")
        if (entry.isCheckable) flags.put("checkable")
        if (entry.isChecked) flags.put("checked")
        if (entry.isSelected) flags.put("selected")
        if (entry.isPassword) flags.put("password")
        if (!entry.isVisible) flags.put("invisible")
        if (!entry.isEnabled) flags.put("disabled")
        if (flags.length() > 0) obj.put("f", flags)
        return obj
    }

    private fun capText(value: String): String =
        if (value.length > MAX_TEXT_CHARS) value.take(MAX_TEXT_CHARS) + "…" else value
}
