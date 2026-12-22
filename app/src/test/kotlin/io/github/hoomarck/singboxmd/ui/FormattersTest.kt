package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.ui.format.LatencyBucket
import io.github.hoomarck.singboxmd.ui.format.formatBytes
import io.github.hoomarck.singboxmd.ui.format.formatDateTime
import io.github.hoomarck.singboxmd.ui.format.formatExpiry
import io.github.hoomarck.singboxmd.ui.format.latencyBucket
import io.github.hoomarck.singboxmd.ui.format.trafficSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class FormattersTest {
    @Test
    fun bytes_useBinaryUnitsAndOneDecimal() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("1023 B", formatBytes(1023))
        assertEquals("1.0 KB", formatBytes(1024))
        assertEquals("1.5 KB", formatBytes(1536))
        assertEquals("2.5 MB", formatBytes(2_621_440))
        assertEquals("1.0 GB", formatBytes(1_073_741_824))
        assertEquals("-1.0 KB", formatBytes(-1024))
    }

    @Test
    fun trafficSummary_clampsAndComputesRemainingPercent() {
        val profile = ProfileItem(
            uploadBytes = 100,
            downloadBytes = 400,
            totalBytes = 1000,
        )
        val summary = trafficSummary(profile)
        assertEquals(500L, summary.usedBytes)
        assertEquals(500L, summary.remainingBytes)
        assertEquals(50, summary.percentUsed)

        val overQuota = trafficSummary(profile.copy(totalBytes = 300))
        assertEquals(0L, overQuota.remainingBytes)
        assertEquals(100, overQuota.percentUsed)

        val unlimited = trafficSummary(profile.copy(totalBytes = null))
        assertNull(unlimited.totalBytes)
        assertNull(unlimited.remainingBytes)
        assertNull(unlimited.percentUsed)
        assertEquals(500L, unlimited.usedBytes)
    }

    @Test
    fun expiryAndTimestamps_tolerateInvalidInput() {
        val epoch = Instant.parse("2027-01-02T03:04:05Z").epochSecond
        assertEquals("2027-01-02", formatExpiry(epoch, ZoneOffset.UTC))
        assertNull(formatExpiry(0, ZoneOffset.UTC))
        assertNull(formatExpiry(null, ZoneOffset.UTC))

        assertEquals(
            "2027-01-02 03:04",
            formatDateTime("2027-01-02T03:04:05Z", ZoneOffset.UTC),
        )
        assertEquals(
            "2027-01-02 11:04",
            formatDateTime("2027-01-02T03:04:05Z", ZoneId.of("Asia/Shanghai")),
        )
        assertEquals(
            "2027-01-02 03:04",
            formatDateTime("2027-01-02T03:04:05+08:00", ZoneId.of("Asia/Shanghai")),
        )
        assertEquals("legacy-text", formatDateTime("legacy-text", ZoneOffset.UTC))
        assertNull(formatDateTime("   ", ZoneOffset.UTC))
    }

    @Test
    fun latencyBuckets_usePositiveDelaysOnly() {
        assertEquals(LatencyBucket.UNKNOWN, latencyBucket(-1))
        assertEquals(LatencyBucket.UNKNOWN, latencyBucket(0))
        assertEquals(LatencyBucket.GOOD, latencyBucket(49))
        assertEquals(LatencyBucket.FAIR, latencyBucket(200))
        assertEquals(LatencyBucket.POOR, latencyBucket(500))
    }
}
