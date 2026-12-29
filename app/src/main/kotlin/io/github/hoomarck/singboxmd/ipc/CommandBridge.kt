package io.github.hoomarck.singboxmd.ipc

/**
 * Transport-neutral command channel to the core's Unix-domain-socket
 * CommandServer. No TCP/HTTP control listener is created anywhere.
 */
interface CommandBridge : AutoCloseable {
    fun connect()
    fun disconnect()
    fun setClashMode(mode: String)
    fun selectOutbound(groupTag: String, itemTag: String)
    fun urlTest(groupTag: String)
    fun closeConnection(connectionId: String)
    fun closeConnections()
    fun clearLogs()

    /** Enables or disables snapshot mapping for the Connections screen. */
    fun setConnectionsObserved(observed: Boolean) {}
}

fun interface CommandBridgeFactory {
    fun create(handler: CommandBridgeHandler, statusIntervalNanos: Long): CommandBridge
}

/** Main-process callbacks; native objects are converted to immutable snapshots immediately. */
interface CommandBridgeHandler {
    fun onConnected()
    fun onDisconnected(message: String)
    fun onClearLogs()
    fun onDefaultLogLevel(level: Int)
    fun onClashModesInitialized(modes: List<String>, currentMode: String)
    fun onClashModeUpdated(mode: String)
    fun onGroups(groups: List<OutboundGroupSnapshot>)
    fun onOutbounds(outbounds: List<OutboundItemSnapshot>)
    fun onLogs(entries: List<LogEntrySnapshot>)
    fun onStatus(status: CoreStatusSnapshot)
    fun onConnections(connections: List<ConnectionSnapshot>)
}
