package io.github.hoomarck.singboxmd.ipc

import android.content.Intent
import io.github.hoomarck.singboxmd.coresync.AppSettingsAstStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class LibboxClientTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun client_publishesStateFlows_controlsCore_reconnects_andPersistsSelections() {
        val filesDir = temporaryFolder.newFolder("client-core").toPath()
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L, 20L),
            statusIntervalNanos = 123_456_789L,
            logCapacity = 2,
        )
        try {
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }
            val bridge = factory.bridges.first()
            assertEquals(123_456_789L, bridge.statusIntervalNanos)
            assertEquals(1, runtime.ensureReadyCount.get())

            bridge.handler.onStatus(
                CoreStatusSnapshot(
                    memoryBytes = 8_388_608L,
                    goroutines = 21,
                    connectionsIn = 3,
                    connectionsOut = 2,
                    trafficAvailable = true,
                    uplinkBytesPerSecond = 1024L,
                    downlinkBytesPerSecond = 2048L,
                    uplinkTotalBytes = 100_000L,
                    downlinkTotalBytes = 200_000L,
                ),
            )
            assertEquals(8_388_608L, client.status.value.memoryBytes)
            assertEquals(1024L, client.status.value.uplinkBytesPerSecond)
            val groups = listOf(
                OutboundGroupSnapshot("节点选择", "selector", true, "香港 01", true, emptyList()),
                OutboundGroupSnapshot("自动选择", "urltest", false, "自动选择", false, emptyList()),
            )
            bridge.handler.onGroups(groups)
            assertEquals(groups, client.groups.value)
            val outbounds = listOf(OutboundItemSnapshot("香港 01", "socks", 100L, 35))
            bridge.handler.onOutbounds(outbounds)
            assertEquals(outbounds, client.outbounds.value)
            bridge.handler.onClashModesInitialized(listOf("rule", "global"), "rule")
            assertEquals("rule", client.clashModes.value.currentMode)
            bridge.handler.onClashModeUpdated("direct")
            assertEquals(listOf("rule", "global", "direct"), client.clashModes.value.modes)
            assertEquals("direct", client.clashModes.value.currentMode)
            val connection = ConnectionSnapshot(
                id = "c1", inbound = "tun-in", inboundType = "tun", ipVersion = 4, network = "tcp",
                source = "172.19.0.1:1234", destination = "example.invalid:443", displayDestination = "example.invalid:443",
                domain = "example.invalid", protocol = "tls", user = "", fromOutbound = "", createdAt = 1L,
                closedAt = 0L, uplink = 10L, downlink = 20L, uplinkTotal = 10L, downlinkTotal = 20L,
                rule = "rule_set", outbound = "节点选择", outboundType = "selector", chains = listOf("节点选择", "日本 01"),
                process = ProcessInfoSnapshot(100L, 10123, "com.example.app", "", listOf("com.example.app")),
            )
            bridge.handler.onConnections(listOf(connection))
            assertEquals(listOf(connection), client.connections.value)

            bridge.handler.onLogs((1..3).map { LogEntrySnapshot(2, "line-$it") })
            assertEquals(listOf("line-2", "line-3"), client.logs.value.map { it.message })
            client.clearLogs()
            await { client.logs.value.isEmpty() && bridge.clearLogsCount.get() == 1 }
            bridge.handler.onLogs(listOf(LogEntrySnapshot(3, "after-clear")))
            assertEquals(listOf("after-clear"), client.logs.value.map { it.message })

            client.selectOutbound("节点选择", "日本 01")
            await { ("节点选择" to "日本 01") in bridge.selections }
            val store = AppSettingsAstStore(filesDir)
            await {
                val selected = store.readSharedSettings()["LastSelectedNodes"] as? JsonObject
                selected?.get("节点选择")?.jsonPrimitive?.content == "日本 01"
            }
            assertEquals("日本 01", (store.readSharedSettings()["LastSelectedNodes"] as JsonObject)["节点选择"]!!.jsonPrimitive.content)
            client.selectOutbound("自动选择", "香港 01")
            await { ("自动选择" to "香港 01") in bridge.selections }
            assertTrue("urltest is not a selector and must not overwrite LastSelectedNodes", "自动选择" !in (store.readSharedSettings()["LastSelectedNodes"] as JsonObject))

            client.setClashMode("Global")
            await { "global" in bridge.clashModes && store.readSharedSettings()["ClashMode"]?.jsonPrimitive?.content == "Global" }
            client.urlTest("节点选择")
            await { "节点选择" in bridge.urlTests }
            client.closeConnection("c1")
            await { "c1" in bridge.closedConnections }
            client.closeConnections()
            await { bridge.closeAllCount.get() == 1 }
            assertEquals("tcp", client.connections.value.single().network)

            bridge.simulateDisconnect("CommandServer socket closed")
            await { factory.bridges.size >= 2 && client.connection.value == CoreConnectionState.CONNECTED }
            assertEquals("CommandServer socket closed", client.lastError.value)
            assertEquals(2, runtime.ensureReadyCount.get())
            assertTrue(factory.bridges[0].disconnectCount.get() >= 1)

            client.disconnect()
            assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
            assertEquals(CoreStatusSnapshot(), client.status.value)
            assertTrue("stale active connections must be cleared on disconnect", client.connections.value.isEmpty())
        } finally {
            client.close()
        }
        assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
    }

    @Test
    fun startStopReload_useBoxRuntimeBridge_andExposeNativeVersion() {
        val filesDir = temporaryFolder.newFolder("runtime-core").toPath()
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(10L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 10,
        )
        try {
            assertEquals("1.14.10-test", client.nativeVersion())
            assertTrue(client.startCore())
            await { runtime.startCount.get() == 1 && client.connection.value == CoreConnectionState.CONNECTED }
            client.reportExternalError("VpnService.Builder.establish() returned null")
            assertEquals("VpnService.Builder.establish() returned null", client.lastError.value)
            client.reloadCore()
            await { runtime.reloadCount.get() == 1 }
            client.stopCore()
            await { runtime.stopCount.get() == 1 }
            assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
        } finally {
            client.close()
        }
    }

    @Test
    fun staleGenerationCallbacks_cannotOverwriteDisconnectOrNewConnectionState() {
        val filesDir = temporaryFolder.newFolder("stale-handlers").toPath()
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory().apply { notifyConnectedOnConnect = false }
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L),
            statusIntervalNanos = 1_000L,
            logCapacity = 4,
        )
        try {
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTING }
            val staleBridge = factory.bridges.first()
            client.disconnect()
            assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
            client.connect()
            await { factory.bridges.size == 2 && client.connection.value == CoreConnectionState.CONNECTING }
            val currentBridge = factory.bridges[1]

            // Late callbacks from the old native client belong to an invalid generation.
            staleBridge.handler.onConnected()
            staleBridge.handler.onDisconnected("stale socket")
            staleBridge.handler.onStatus(CoreStatusSnapshot(memoryBytes = 999L))
            staleBridge.handler.onClashModeUpdated("stale-mode")
            assertEquals(CoreConnectionState.CONNECTING, client.connection.value)
            assertEquals(0L, client.status.value.memoryBytes)
            assertEquals(null, client.lastError.value)
            assertEquals(ClashModesSnapshot(), client.clashModes.value)

            // Only the current generation may publish connected state and snapshots.
            currentBridge.handler.onConnected()
            assertEquals(CoreConnectionState.CONNECTED, client.connection.value)
            currentBridge.handler.onStatus(CoreStatusSnapshot(memoryBytes = 4096L, uplinkBytesPerSecond = 77L))
            assertEquals(4096L, client.status.value.memoryBytes)
            assertEquals(77L, client.status.value.uplinkBytesPerSecond)

            client.disconnect()
            assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
            staleBridge.handler.onConnected()
            currentBridge.handler.onConnected()
            assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
        } finally {
            client.close()
        }
    }

    private fun await(timeoutMs: Long = 4_000L, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (!condition()) {
            if (System.nanoTime() > deadline) throw AssertionError("Timed out waiting for asynchronous LibboxClient state")
            Thread.sleep(10L)
        }
    }

    private class FakeRuntimeBridge : BoxRuntimeBridge {
        val ensureReadyCount = AtomicInteger()
        val startCount = AtomicInteger()
        val stopCount = AtomicInteger()
        val reloadCount = AtomicInteger()

        override fun ensureNativeReady() {
            ensureReadyCount.incrementAndGet()
        }

        override fun nativeVersion(): String = "1.14.10-test"

        override fun vpnConsentIntent(): Intent? = null

        override fun startCoreService() {
            startCount.incrementAndGet()
        }

        override fun stopCoreService() {
            stopCount.incrementAndGet()
        }

        override fun reloadCoreService() {
            reloadCount.incrementAndGet()
        }
    }

    private class FakeBridgeFactory : CommandBridgeFactory {
        val bridges = CopyOnWriteArrayList<FakeCommandBridge>()
        var notifyConnectedOnConnect: Boolean = true
        override fun create(handler: CommandBridgeHandler, statusIntervalNanos: Long): CommandBridge {
            val bridge = FakeCommandBridge(handler, statusIntervalNanos, notifyConnectedOnConnect)
            bridges.add(bridge)
            return bridge
        }
    }

    private class FakeCommandBridge(
        val handler: CommandBridgeHandler,
        val statusIntervalNanos: Long,
        private val notifyConnectedOnConnect: Boolean = true,
    ) : CommandBridge {
        val disconnectCount = AtomicInteger()
        val clearLogsCount = AtomicInteger()
        val closeAllCount = AtomicInteger()
        val selections = CopyOnWriteArrayList<Pair<String, String>>()
        val clashModes = CopyOnWriteArrayList<String>()
        val urlTests = CopyOnWriteArrayList<String>()
        val closedConnections = CopyOnWriteArrayList<String>()

        override fun connect() {
            if (notifyConnectedOnConnect) handler.onConnected()
        }

        override fun disconnect() {
            disconnectCount.incrementAndGet()
        }

        override fun setClashMode(mode: String) {
            clashModes.add(mode)
        }

        override fun selectOutbound(groupTag: String, itemTag: String) {
            selections.add(groupTag to itemTag)
        }

        override fun urlTest(groupTag: String) {
            urlTests.add(groupTag)
        }

        override fun closeConnection(connectionId: String) {
            closedConnections.add(connectionId)
        }

        override fun closeConnections() {
            closeAllCount.incrementAndGet()
        }

        override fun clearLogs() {
            clearLogsCount.incrementAndGet()
        }

        override fun close() = Unit

        fun simulateDisconnect(reason: String) {
            handler.onDisconnected(reason)
        }
    }
}
