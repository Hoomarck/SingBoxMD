package io.github.hoomarck.singboxmd.ipc

import java.util.Locale
import kotlin.math.min

enum class CoreConnectionState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

/** Immutable snapshot of libbox StatusMessage (all getters are read before the callback returns). */
data class CoreStatusSnapshot(
    val memoryBytes: Long = 0L,
    val goroutines: Int = 0,
    val connectionsIn: Int = 0,
    val connectionsOut: Int = 0,
    val trafficAvailable: Boolean = false,
    val uplinkBytesPerSecond: Long = 0L,
    val downlinkBytesPerSecond: Long = 0L,
    val uplinkTotalBytes: Long = 0L,
    val downlinkTotalBytes: Long = 0L,
)

data class OutboundItemSnapshot(
    val tag: String,
    val type: String,
    val urlTestTime: Long,
    val urlTestDelayMs: Int,
)

data class OutboundGroupSnapshot(
    val tag: String,
    val type: String,
    val selectable: Boolean,
    val selected: String,
    val expanded: Boolean,
    val items: List<OutboundItemSnapshot>,
)

data class ClashModesSnapshot(
    val modes: List<String> = emptyList(),
    val currentMode: String = "",
)

data class ProcessInfoSnapshot(
    val processId: Long = 0L,
    val userId: Int = 0,
    val userName: String = "",
    val processPath: String = "",
    val packageNames: List<String> = emptyList(),
)

data class ConnectionSnapshot(
    val id: String,
    val inbound: String,
    val inboundType: String,
    val ipVersion: Int,
    val network: String,
    val source: String,
    val destination: String,
    val displayDestination: String,
    val domain: String,
    val protocol: String,
    val user: String,
    val fromOutbound: String,
    val createdAt: Long,
    val closedAt: Long,
    val uplink: Long,
    val downlink: Long,
    val uplinkTotal: Long,
    val downlinkTotal: Long,
    val rule: String,
    val outbound: String,
    val outboundType: String,
    val chains: List<String>,
    val process: ProcessInfoSnapshot?,
)

data class LogEntrySnapshot(val level: Int, val message: String, val id: Long = 0L)

/** Bounded in-memory log history used as the Flow's snapshot backing store. */
class LogRingBuffer(val capacity: Int = DEFAULT_CAPACITY) {
    init {
        require(capacity > 0) { "Log ring capacity must be positive" }
    }

    private val entries = ArrayDeque<LogEntrySnapshot>(min(capacity, 128))
    // Monotonic across evictions and clear() so Compose keys never collide.
    private var nextId: Long = 1L

    @Synchronized
    fun add(entry: LogEntrySnapshot) {
        val assigned = if (entry.id == 0L) {
            entry.copy(id = nextId++)
        } else {
            if (entry.id >= nextId) nextId = entry.id + 1
            entry
        }
        if (entries.size == capacity) entries.removeFirst()
        entries.addLast(assigned)
    }

    @Synchronized
    fun addAll(newEntries: Iterable<LogEntrySnapshot>) {
        for (entry in newEntries) add(entry)
    }

    @Synchronized
    fun clear() = entries.clear()

    @Synchronized
    fun snapshot(): List<LogEntrySnapshot> = entries.toList()

    companion object {
        const val DEFAULT_CAPACITY: Int = 2000
    }
}

/** Human-readable per-second rate for notification/status surfaces. */
fun formatRate(bytesPerSecond: Long): String {
    var value = bytesPerSecond.coerceAtLeast(0L).toDouble()
    if (value < 1024.0) return "${value.toLong()} B/s"
    val units = arrayOf("KB/s", "MB/s", "GB/s", "TB/s")
    var unit = -1
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return String.format(Locale.ROOT, "%.1f %s", value, units[unit])
}

/**
 * Libbox mode names are normally lowercase. Keep an exact advertised spelling
 * when available and otherwise normalize the three supported modes.
 */
fun normalizeClashMode(requested: String, advertised: List<String> = emptyList()): String {
    val trimmed = requested.trim()
    advertised.firstOrNull { it.equals(trimmed, ignoreCase = true) }?.let { return it }
    return when (trimmed.lowercase(Locale.ROOT)) {
        "global" -> "global"
        "direct" -> "direct"
        else -> "rule"
    }
}

/** Shared app_settings uses the Windows UI spelling Rule/Global/Direct. */
fun persistedClashMode(libboxMode: String): String = when (libboxMode.trim().lowercase(Locale.ROOT)) {
    "global" -> "Global"
    "direct" -> "Direct"
    else -> "Rule"
}
