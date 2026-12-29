package io.github.hoomarck.singboxmd.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreSnapshotsTest {
    @Test
    fun logRingBuffer_keepsNewestEntriesWithinCapacity_andSnapshotIsIndependent() {
        val buffer = LogRingBuffer(3)
        buffer.add(LogEntrySnapshot(1, "one"))
        buffer.addAll((2..5).map { LogEntrySnapshot(2, "line-$it") })
        assertEquals(listOf("line-3", "line-4", "line-5"), buffer.snapshot().map { it.message })
        val snapshot = buffer.snapshot()
        buffer.add(LogEntrySnapshot(3, "newest"))
        assertEquals(3, snapshot.size)
        assertEquals("line-3", snapshot.first().message)
        assertEquals(listOf("line-4", "line-5", "newest"), buffer.snapshot().map { it.message })
        buffer.clear()
        assertTrue(buffer.snapshot().isEmpty())
        assertThrows(IllegalArgumentException::class.java) { LogRingBuffer(0) }
    }

    @Test
    fun logRingBuffer_assignsMonotonicStableIdsAcrossEvictionAndClear() {
        val buffer = LogRingBuffer(3)
        buffer.add(LogEntrySnapshot(1, "one"))
        buffer.addAll((2..5).map { LogEntrySnapshot(2, "line-$it") })
        assertEquals(listOf(3L, 4L, 5L), buffer.snapshot().map { it.id })
        val survivingBefore = buffer.snapshot().drop(1).associate { it.message to it.id }
        buffer.add(LogEntrySnapshot(3, "newest"))
        val remaining = buffer.snapshot()
        assertEquals(listOf(4L, 5L, 6L), remaining.map { it.id })
        assertEquals(survivingBefore.getValue("line-4"), remaining.first { it.message == "line-4" }.id)
        assertEquals(survivingBefore.getValue("line-5"), remaining.first { it.message == "line-5" }.id)
        buffer.clear()
        buffer.add(LogEntrySnapshot(2, "after-clear"))
        assertEquals(listOf(7L), buffer.snapshot().map { it.id })
        buffer.add(LogEntrySnapshot(2, "explicit", id = 100L))
        buffer.add(LogEntrySnapshot(2, "auto"))
        assertEquals(listOf(7L, 100L, 101L), buffer.snapshot().map { it.id })
    }

    @Test
    fun formatRate_handlesZeroBytesBinaryUnitsAndNegativeInput() {
        assertEquals("0 B/s", formatRate(0))
        assertEquals("512 B/s", formatRate(512))
        assertEquals("1.0 KB/s", formatRate(1024))
        assertEquals("1.5 MB/s", formatRate(1024L * 1024L + 512L * 1024L))
        assertEquals("0 B/s", formatRate(-1))
        assertNotEquals(formatRate(1024), formatRate(1024L * 1024L))
    }

    @Test
    fun clashMode_helpers_normalizeLibboxAndPersistWindowsSpelling() {
        assertEquals("global", normalizeClashMode(" Global "))
        assertEquals("direct", normalizeClashMode("DIRECT"))
        assertEquals("rule", normalizeClashMode("unexpected"))
        assertEquals("Global", normalizeClashMode("global", listOf("Rule", "Global", "Direct")))
        assertEquals("Rule", persistedClashMode("rule"))
        assertEquals("Direct", persistedClashMode("DIRECT"))
        assertEquals("Global", persistedClashMode("Global"))
    }
}
