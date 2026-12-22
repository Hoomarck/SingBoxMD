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
