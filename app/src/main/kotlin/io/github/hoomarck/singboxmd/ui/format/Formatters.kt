package io.github.hoomarck.singboxmd.ui.format

import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.ui.TrafficSummary
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val EXPIRY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val DATE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** Binary units with a stable one-decimal precision, shared by profile/backup cards. */
fun formatBytes(bytes: Long): String {
    val value = abs(bytes).toDouble()
    if (value < 1024.0) return "${bytes.coerceAtLeast(0L)} B"
    val units = arrayOf("KB", "MB", "GB", "TB", "PB")
    var scaled = value
    var unit = -1
    while (scaled >= 1024.0 && unit < units.lastIndex) {
        scaled /= 1024.0
        unit++
    }
    val rendered = String.format(Locale.ROOT, "%.1f", scaled)
    return if (bytes < 0) "-$rendered ${units[unit]}" else "$rendered ${units[unit]}"
}

fun trafficSummary(profile: ProfileItem): TrafficSummary {
    val upload = profile.uploadBytes ?: 0L
    val download = profile.downloadBytes ?: 0L
    val used = (upload + download).coerceAtLeast(0L)
    val total = profile.totalBytes?.takeIf { it > 0L }
    val remaining = total?.let { (it - used).coerceAtLeast(0L) }
    val percent = total?.let { ((used.toDouble() / it.toDouble()) * 100.0).toInt().coerceIn(0, 100) }
    return TrafficSummary(usedBytes = used, totalBytes = total, remainingBytes = remaining, percentUsed = percent)
}

/** Subscription-Userinfo.expire is a Unix epoch in seconds; invalid/zero values are not shown. */
fun formatExpiry(epochSeconds: Long?, zone: ZoneId = ZoneId.systemDefault()): String? {
    if (epochSeconds == null || epochSeconds <= 0L) return null
    return runCatching {
        Instant.ofEpochSecond(epochSeconds).atZone(zone).format(EXPIRY_FORMATTER)
    }.getOrNull()
}

/** Formats ISO-8601 profile/backup timestamps and keeps unknown legacy text readable. */
fun formatDateTime(raw: String?, zone: ZoneId = ZoneId.systemDefault()): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    return runCatching {
        OffsetDateTime.parse(text).atZoneSameInstant(zone).format(DATE_TIME_FORMATTER)
    }.recoverCatching {
        Instant.parse(text).atZone(zone).format(DATE_TIME_FORMATTER)
    }.getOrElse { text }
}

/** Latency quality buckets use only theme tokens at the call site. */
enum class LatencyBucket { GOOD, FAIR, POOR, UNKNOWN }

fun latencyBucket(delayMs: Int): LatencyBucket = when {
    delayMs <= 0 -> LatencyBucket.UNKNOWN
    delayMs < 200 -> LatencyBucket.GOOD
    delayMs < 500 -> LatencyBucket.FAIR
    else -> LatencyBucket.POOR
}
