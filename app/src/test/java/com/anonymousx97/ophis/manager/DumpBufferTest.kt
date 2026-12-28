package com.anonymousx97.ophis.manager

import com.anonymousx97.ophis.service.ScreenSnapshot
import com.anonymousx97.ophis.service.SnapshotBounds
import com.anonymousx97.ophis.service.SnapshotEntry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DumpBufferTest {

    @Before
    fun setUp() {
        DumpBuffer.clear()
    }

    private fun entry(
        ref: Int?,
        text: String? = null,
        pkg: String? = "com.whatsapp",
        isPassword: Boolean = false
    ) = SnapshotEntry(
        ref = ref,
        parentRef = null,
        depth = 1,
        viewId = "com.whatsapp:id/entry",
        className = "android.widget.EditText",
        packageName = pkg,
        text = text,
        contentDesc = null,
        hintText = null,
        bounds = SnapshotBounds(0, 10, 200, 60),
        actions = listOf(16),
        isClickable = true,
        isLongClickable = false,
        isEditable = true,
        isScrollable = false,
        isFocusable = true,
        isFocused = false,
        isCheckable = false,
        isChecked = false,
        isSelected = false,
        isEnabled = true,
        isVisible = true,
        isPassword = isPassword
    )

    @Test
    fun appendSnapshotWritesCompactValidJsonAndTruncatesLongText() {
        val longText = "a".repeat(DumpBuffer.MAX_TEXT_CHARS + 50)
        val snap = ScreenSnapshot(
            packageName = "com.whatsapp",
            truncated = true,
            count = 2,
            nodes = listOf(
                entry(ref = 1, text = longText),
                entry(ref = null, text = "[REDACTED]", pkg = "com.other", isPassword = true)
            ),
            root = null
        )

        DumpBuffer.appendSnapshot(snap)
        val lines = DumpBuffer.dump().lines()
        assertEquals(3, lines.size)

        val header = JSONObject(lines[0])
        assertEquals("dump", header.getString("type"))
        assertEquals("com.whatsapp", header.getString("pkg"))
        assertEquals(2, header.getInt("count"))
        assertTrue(header.getBoolean("truncated"))

        val first = JSONObject(lines[1])
        assertEquals(1, first.getInt("ref"))
        assertEquals(DumpBuffer.MAX_TEXT_CHARS + 1, first.getString("text").length)
        assertTrue(first.getString("text").endsWith("…"))
        assertFalse(first.has("pkg"))

        val second = JSONObject(lines[2])
        assertEquals("com.other", second.getString("pkg"))
        assertEquals("[REDACTED]", second.getString("text"))
        assertFalse(second.has("ref"))
        assertTrue(second.getJSONArray("f").toString().contains("password"))
    }

    @Test
    fun capsBufferAtMaxLinesDroppingOldest() {
        val nodes = (1..(DumpBuffer.MAX_LINES + 20)).map { entry(ref = it, text = "msg-$it") }
        DumpBuffer.appendSnapshot(
            ScreenSnapshot(
                packageName = "com.whatsapp",
                truncated = false,
                count = nodes.size,
                nodes = nodes,
                root = null
            )
        )
        assertEquals(DumpBuffer.MAX_LINES, DumpBuffer.size())
        val dumped = DumpBuffer.dump()
        assertFalse(dumped.contains("\"msg-1\""))
        assertTrue(dumped.contains("\"msg-${DumpBuffer.MAX_LINES + 20}\""))
    }

    @Test
    fun clearEmptiesBuffer() {
        DumpBuffer.appendSnapshot(
            ScreenSnapshot("com.whatsapp", false, 1, listOf(entry(1, "hi")), null)
        )
        assertEquals(2, DumpBuffer.size())
        DumpBuffer.clear()
        assertEquals(0, DumpBuffer.size())
        assertEquals("", DumpBuffer.dump())
    }
}
