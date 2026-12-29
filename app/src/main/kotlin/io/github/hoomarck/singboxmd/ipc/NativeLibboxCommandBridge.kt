package io.github.hoomarck.singboxmd.ipc

import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.Connection
import io.nekohasekai.libbox.ConnectionEventIterator
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.ConnectionIterator
import io.nekohasekai.libbox.Connections as LibboxConnections
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.OutboundGroup
import io.nekohasekai.libbox.OutboundGroupItem
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator

/** Default real adapter over the official gomobile-generated libbox CommandClient. */
class NativeLibboxCommandBridgeFactory : CommandBridgeFactory {
    override fun create(handler: CommandBridgeHandler, statusIntervalNanos: Long): CommandBridge =
        NativeLibboxCommandBridge(handler, statusIntervalNanos)
}

/**
 * Direct binding to libbox's native CommandClient (UDS IPC).
 * CommandClientOptions.statusInterval is expressed in nanoseconds by libbox.
 */
class NativeLibboxCommandBridge(
    private val handler: CommandBridgeHandler,
    statusIntervalNanos: Long = DEFAULT_STATUS_INTERVAL_NANOS,
) : CommandBridge {
    private val nativeConnections = LibboxConnections()

    // Incremental events are always applied to the native table; expensive
    // active-state filtering/snapshot conversion only runs while observed.
    @Volatile
    private var connectionsObserved = false

    private val clientHandler = object : CommandClientHandler {
        override fun connected() = handler.onConnected()

        // gomobile Java stubs expose every Go string/interface argument as a
        // platform type that may be null at runtime. Keep nullable parameters so
        // the compiler never inserts a non-null check at the JNI boundary.
        override fun disconnected(message: String?) = handler.onDisconnected(message ?: "")

        override fun clearLogs() = handler.onClearLogs()

        override fun setDefaultLogLevel(level: Int) = handler.onDefaultLogLevel(level)

        override fun initializeClashMode(modeList: StringIterator?, currentMode: String?) {
            handler.onClashModesInitialized(modeList.readStrings(), currentMode ?: "")
        }

        override fun updateClashMode(newMode: String?) = handler.onClashModeUpdated(newMode ?: "")

        override fun writeGroups(message: OutboundGroupIterator?) {
            if (message == null) return
            val groups = ArrayList<OutboundGroupSnapshot>()
            while (message.hasNext()) {
                val group = message.next()
                groups.add(group.toSnapshot())
            }
            handler.onGroups(groups)
        }

        override fun writeOutbounds(message: OutboundGroupItemIterator?) {
            if (message == null) return
            handler.onOutbounds(message.readItems())
        }

        override fun writeLogs(message: LogIterator?) {
            if (message == null) return
            val entries = ArrayList<LogEntrySnapshot>()
            while (message.hasNext()) {
                val entry = message.next()
                entries.add(LogEntrySnapshot(entry.level, entry.message ?: ""))
            }
            handler.onLogs(entries)
        }

        override fun writeStatus(message: StatusMessage?) {
            if (message == null) return
            handler.onStatus(
                CoreStatusSnapshot(
                    memoryBytes = message.memory,
                    goroutines = message.goroutines,
                    connectionsIn = message.connectionsIn,
                    connectionsOut = message.connectionsOut,
                    trafficAvailable = message.trafficAvailable,
                    uplinkBytesPerSecond = message.uplink,
                    downlinkBytesPerSecond = message.downlink,
                    uplinkTotalBytes = message.uplinkTotal,
                    downlinkTotalBytes = message.downlinkTotal,
                ),
            )
        }

        override fun writeConnectionEvents(events: ConnectionEvents?) {
            if (events == null) return
            val snapshots = synchronized(nativeConnections) {
                nativeConnections.applyEvents(events)
                if (!connectionsObserved) return@synchronized null
                snapshotActiveConnectionsLocked()
            }
            if (snapshots != null) handler.onConnections(snapshots)
        }
    }

    private val options: CommandClientOptions = CommandClientOptions().apply {
        statusInterval = statusIntervalNanos
        addCommand(Libbox.CommandLog)
        addCommand(Libbox.CommandStatus)
        addCommand(Libbox.CommandGroup)
        addCommand(Libbox.CommandClashMode)
        addCommand(Libbox.CommandConnections)
        addCommand(Libbox.CommandOutbounds)
    }

    private val client: CommandClient = checkNotNull(Libbox.newCommandClient(clientHandler, options)) {
        "libbox.newCommandClient returned null"
    }

    override fun connect() = client.connect()

    override fun disconnect() = client.disconnect()

    override fun setClashMode(mode: String) = client.setClashMode(mode)

    override fun selectOutbound(groupTag: String, itemTag: String) = client.selectOutbound(groupTag, itemTag)

    override fun urlTest(groupTag: String) = client.urlTest(groupTag)

    override fun closeConnection(connectionId: String) = client.closeConnection(connectionId)

    override fun closeConnections() = client.closeConnections()

    override fun clearLogs() = client.clearLogs()

    override fun setConnectionsObserved(observed: Boolean) {
        connectionsObserved = observed
        if (!observed) return
        val snapshots = synchronized(nativeConnections) { snapshotActiveConnectionsLocked() }
        handler.onConnections(snapshots)
    }

    private fun snapshotActiveConnectionsLocked(): List<ConnectionSnapshot> {
        nativeConnections.filterState(Libbox.ConnectionStateActive.toInt())
        nativeConnections.sortByDate()
        val iterator: ConnectionIterator = nativeConnections.iterator()
        val list = ArrayList<ConnectionSnapshot>()
        while (iterator.hasNext()) list.add(iterator.next().toSnapshot())
        return list
    }

    override fun close() {
        runCatching { client.disconnect() }
    }

    private companion object {
        const val DEFAULT_STATUS_INTERVAL_NANOS: Long = 1_000_000_000L
    }
}

private fun StringIterator?.readStrings(): List<String> {
    if (this == null) return emptyList()
    val result = ArrayList<String>()
    while (hasNext()) result.add(next() ?: "")
    return result
}

private fun OutboundGroupItemIterator.readItems(): List<OutboundItemSnapshot> {
    val result = ArrayList<OutboundItemSnapshot>()
    while (hasNext()) {
        val item: OutboundGroupItem = next()
        result.add(
            OutboundItemSnapshot(
                tag = item.tag ?: "",
                type = item.type ?: "",
                urlTestTime = item.urlTestTime,
                urlTestDelayMs = item.urlTestDelay,
            ),
        )
    }
    return result
}

private fun OutboundGroup.toSnapshot(): OutboundGroupSnapshot = OutboundGroupSnapshot(
    tag = tag ?: "",
    type = type ?: "",
    selectable = selectable,
    selected = selected ?: "",
    expanded = isExpand,
    items = items?.readItems() ?: emptyList(),
)

private fun Connection.toSnapshot(): ConnectionSnapshot {
    val rawProcess = runCatching { processInfo }.getOrNull()
    val process = rawProcess?.let {
        ProcessInfoSnapshot(
            processId = it.processID,
            userId = it.userID,
            userName = it.userName ?: "",
            processPath = it.processPath ?: "",
            packageNames = it.packageNames()?.readStrings() ?: emptyList(),
        )
    }
    return ConnectionSnapshot(
        id = id ?: "",
        inbound = inbound ?: "",
        inboundType = inboundType ?: "",
        ipVersion = ipVersion,
        network = network ?: "",
        source = source ?: "",
        destination = destination ?: "",
        displayDestination = runCatching { displayDestination() }.getOrNull() ?: (domain ?: destination ?: ""),
        domain = domain ?: "",
        protocol = protocol ?: "",
        user = user ?: "",
        fromOutbound = fromOutbound ?: "",
        createdAt = createdAt,
        closedAt = closedAt,
        uplink = uplink,
        downlink = downlink,
        uplinkTotal = uplinkTotal,
        downlinkTotal = downlinkTotal,
        rule = rule ?: "",
        outbound = outbound ?: "",
        outboundType = outboundType ?: "",
        chains = chain()?.readStrings() ?: emptyList(),
        process = process,
    )
}
