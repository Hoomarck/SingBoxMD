package io.github.hoomarck.singboxmd.ipc

import android.content.Intent
import io.github.hoomarck.singboxmd.coresync.AppSettingsAstStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LibboxClientTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val liveBg = ProcessSnapshot(
        commandLine = "io.github.hoomarck.singboxmd:bg",
        startTicks = "123456",
        bootId = "boot-1",
    )

    private class FakeProbe(var snapshot: ProcessSnapshot?) : ProcessProbe {
        override fun inspect(pid: Int): ProcessSnapshot? = snapshot
    }

    private val canceledMessage = "status stream recv: rpc error: code = Canceled desc = context canceled"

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

    @Test
    fun reloadCore_suppressesExpectedCanceledDisconnect_andNormalStatusKeepsLastErrorClear() {
        val filesDir = temporaryFolder.newFolder("reload-canceled").toPath()
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L, 20L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 4,
        )
        try {
            client.reloadCore()
            await { runtime.reloadCount.get() == 1 }
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }

            // :bg cancels the old command stream while hot-reloading config.
            factory.bridges[0].simulateDisconnect(canceledMessage)
            await { factory.bridges.size >= 2 && client.connection.value == CoreConnectionState.CONNECTED }
            assertNull("expected hot-reload cancellation must not surface as a UI error", client.lastError.value)

            // A second cancellation shortly after the reload request stays hidden too.
            factory.bridges[1].simulateDisconnect(canceledMessage)
            await { factory.bridges.size >= 3 && client.connection.value == CoreConnectionState.CONNECTED }
            assertNull("repeated transient cancellation must not surface", client.lastError.value)

            factory.bridges[2].handler.onStatus(CoreStatusSnapshot(memoryBytes = 2048L, trafficAvailable = true))
            await { client.status.value.memoryBytes == 2048L }
            assertNull("normal status frames keep the transient error cleared", client.lastError.value)
        } finally {
            client.close()
        }
    }

    @Test
    fun canceledDisconnect_whileCoreMarkerIsRunning_isSuppressedWithoutReloadRequest() {
        val filesDir = temporaryFolder.newFolder("running-marker-canceled").toPath()
        val marker = CoreProcessMarker(filesDir, FakeProbe(liveBg))
        marker.markRunning(4321)
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L, 20L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 4,
            processMarker = marker,
        )
        try {
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }

            factory.bridges[0].simulateDisconnect(canceledMessage)
            await { factory.bridges.size >= 2 && client.connection.value == CoreConnectionState.CONNECTED }
            assertNull("running :bg means the canceled stream is an expected reconnect", client.lastError.value)
            factory.bridges[1].handler.onStatus(CoreStatusSnapshot(memoryBytes = 512L, trafficAvailable = true))
            await { client.status.value.memoryBytes == 512L }
            assertNull(client.lastError.value)
        } finally {
            client.close()
        }
    }

    @Test
    fun startCore_transitionWindowSuppressesContextCanceledAndEofUntilReconnectSucceeds() {
        val filesDir = temporaryFolder.newFolder("start-transition-suppress").toPath()
        // Marker is intentionally NOT running (stale/unavailable during startup window).
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L, 20L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 4,
        )
        try {
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }

            // Pre-existing stale transient error is cleared by an explicit startCore().
            client.reportExternalError(canceledMessage)
            assertEquals(canceledMessage, client.lastError.value)
            assertTrue(client.startCore())
            await { runtime.startCount.get() == 1 }
            assertNull("startCore must clear prior transient stream cancellation", client.lastError.value)

            // Old CommandServer gets torn down by startOrReloadService while marker isn't ready yet.
            factory.bridges[0].simulateDisconnect(canceledMessage)
            await { factory.bridges.size >= 2 && client.connection.value == CoreConnectionState.CONNECTED }
            assertNull("context canceled during startCore transition must be suppressed", client.lastError.value)

            // Next connection is cut again with connections stream recv: EOF during transition.
            factory.bridges[1].simulateDisconnect("connections stream recv: EOF")
            await { factory.bridges.size >= 3 && client.connection.value == CoreConnectionState.CONNECTED }
            assertNull("stream EOF during startCore transition must be suppressed", client.lastError.value)

            // New server finishes starting and delivers a normal status frame.
            factory.bridges[2].handler.onStatus(CoreStatusSnapshot(memoryBytes = 4096L, trafficAvailable = true))
            await { client.status.value.memoryBytes == 4096L }
            assertNull(client.lastError.value)

            // Explicit stopCore clears the transition window; later cancellations with no live marker are real.
            client.stopCore()
            await { runtime.stopCount.get() == 1 }
            client.connect()
            await { factory.bridges.size >= 4 && client.connection.value == CoreConnectionState.CONNECTED }
            factory.bridges.last().simulateDisconnect("connections stream recv: EOF")
            await { client.lastError.value == "connections stream recv: EOF" }
        } finally {
            client.close()
        }
    }

    @Test
    fun transientCanceledError_outsideReloadAndStoppedCore_isReportedThenClearedByNormalStatus() {
        val filesDir = temporaryFolder.newFolder("transient-visible").toPath()
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L, 20L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 4,
        )
        try {
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }

            // Neither reloading nor marker-running: keep existing behavior.
            factory.bridges[0].simulateDisconnect(canceledMessage)
            await { client.lastError.value == canceledMessage }
            await { factory.bridges.size >= 2 && client.connection.value == CoreConnectionState.CONNECTED }
            assertEquals(canceledMessage, client.lastError.value)

            // Reconnect alone does not wipe it; a normal status frame proves health.
            factory.bridges[1].handler.onStatus(CoreStatusSnapshot(memoryBytes = 1024L, trafficAvailable = true))
            await { client.lastError.value == null }
            assertEquals(1024L, client.status.value.memoryBytes)

            // Stream EOF from another CommandClient stream follows the same rules.
            val streamEof = "connections stream recv: EOF"
            factory.bridges[1].simulateDisconnect(streamEof)
            await { client.lastError.value == streamEof }
            await { factory.bridges.size >= 3 && client.connection.value == CoreConnectionState.CONNECTED }
            assertEquals(streamEof, client.lastError.value)
            factory.bridges[2].handler.onStatus(CoreStatusSnapshot(memoryBytes = 2048L, trafficAvailable = true))
            await { client.lastError.value == null }
            assertEquals(2048L, client.status.value.memoryBytes)
        } finally {
            client.close()
        }
    }

    @Test
    fun reloadCore_streamEofFromOtherCommandStreams_isAlsoSuppressed() {
        val filesDir = temporaryFolder.newFolder("reload-eof").toPath()
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L, 20L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 4,
        )
        try {
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }
            client.reloadCore()
            await { runtime.reloadCount.get() == 1 }

            factory.bridges[0].simulateDisconnect("connections stream recv: EOF")
            await { factory.bridges.size >= 2 && client.connection.value == CoreConnectionState.CONNECTED }
            assertNull("stream EOF during hot reload must not surface as a UI error", client.lastError.value)
            factory.bridges[1].handler.onStatus(CoreStatusSnapshot(memoryBytes = 777L, trafficAvailable = true))
            await { client.status.value.memoryBytes == 777L }
            assertNull(client.lastError.value)
        } finally {
            client.close()
        }
    }

    @Test
    fun realFailures_areNeverMaskedByTransientCancelationHandling() {
        val filesDir = temporaryFolder.newFolder("real-failures").toPath()
        val marker = CoreProcessMarker(filesDir, FakeProbe(liveBg))
        marker.markRunning(4321)
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L, 20L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 4,
            processMarker = marker,
        )
        try {
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }
            val realFailure = "缺少 2 个本地规则集：a.srs、b.srs。请前往「设置 → 规则集管理」补齐后重试。"
            client.reportExternalError(realFailure)
            assertEquals(realFailure, client.lastError.value)

            factory.bridges[0].handler.onStatus(CoreStatusSnapshot(memoryBytes = 4096L, trafficAvailable = true))
            await { client.status.value.memoryBytes == 4096L }
            assertEquals("normal status frame must not clear real failures", realFailure, client.lastError.value)

            client.reloadCore()
            await { runtime.reloadCount.get() == 1 }
            assertEquals("reloadCore must not clear real failures", realFailure, client.lastError.value)

            val realDisconnect = "CommandServer socket closed"
            factory.bridges[0].simulateDisconnect(realDisconnect)
            await { factory.bridges.size >= 2 && client.connection.value == CoreConnectionState.CONNECTED }
            await { client.lastError.value == realDisconnect }
            factory.bridges[1].handler.onStatus(CoreStatusSnapshot(memoryBytes = 8192L, trafficAvailable = true))
            await { client.status.value.memoryBytes == 8192L }
            assertEquals("non-cancellation disconnect errors stay visible", realDisconnect, client.lastError.value)
        } finally {
            client.close()
        }
    }

    @Test
    fun transientCancelationClassifier_matchesOnlyExpectedGrpcCanceledWording() {
        assertTrue(LibboxClient.isTransientIpcCancelation(canceledMessage))
        assertTrue(LibboxClient.isTransientIpcCancelation("context canceled"))
        assertTrue(LibboxClient.isTransientIpcCancelation("rpc error: code = Canceled desc = stream closed"))
        assertTrue(LibboxClient.isTransientIpcCancelation("  CANCELED "))
        assertTrue(LibboxClient.isTransientIpcCancelation("connections stream recv: EOF"))
        assertTrue(LibboxClient.isTransientIpcCancelation("status stream recv: EOF"))
        assertTrue(LibboxClient.isTransientIpcCancelation("EOF"))
        assertFalse(LibboxClient.isTransientIpcCancelation(""))
        assertFalse(LibboxClient.isTransientIpcCancelation("CommandServer socket closed"))
        assertFalse(LibboxClient.isTransientIpcCancelation("unexpected EOF while parsing config"))
        assertFalse(LibboxClient.isTransientIpcCancelation("VpnService.Builder.establish() returned null"))
        assertFalse(LibboxClient.isTransientIpcCancelation("没有可用的订阅配置，请先导入订阅或 config.json"))
    }

    @Test
    fun commandSuccess_onlyClearsCommandErrors_andKeepsExternalCoreErrorsVisible() {
        val filesDir = temporaryFolder.newFolder("command-error-scope").toPath()
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 4,
        )
        try {
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }
            val bridge = factory.bridges.first()

            // A core/VPN error published outside launchCommand must survive a successful command.
            client.reportExternalError("VpnService.Builder.establish() returned null")
            client.clearLogs()
            await { bridge.clearLogsCount.get() == 1 }
            Thread.sleep(80L)
            assertEquals(
                "successful command must not clear an external core error",
                "VpnService.Builder.establish() returned null",
                client.lastError.value,
            )

            // Command failures are still surfaced...
            bridge.clearLogsFailure = IllegalStateException("bridge busy")
            client.clearLogs()
            await { client.lastError.value == "clearLogs: bridge busy" }

            // ...and a later successful command clears that command error only.
            bridge.clearLogsFailure = null
            client.clearLogs()
            await { bridge.clearLogsCount.get() == 2 && client.lastError.value == null }

            // External errors remain protected after any number of successful commands.
            client.reportExternalError("reload failed in :bg")
            client.urlTest("节点选择")
            await { "节点选择" in bridge.urlTests }
            Thread.sleep(80L)
            assertEquals("reload failed in :bg", client.lastError.value)
        } finally {
            client.close()
        }
    }

    @Test
    fun connectionsObservation_defaultsOff_propagatesToggle_andResyncsAfterReconnect() {
        val filesDir = temporaryFolder.newFolder("connections-observed").toPath()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = FakeRuntimeBridge(),
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 4,
        )
        try {
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }
            val first = factory.bridges.first()
            await { first.observedStates.isNotEmpty() }
            assertEquals("connections should default to unobserved", false, first.observedStates.last())

            client.setConnectionsObserved(true)
            await { first.observedStates.lastOrNull() == true }

            first.simulateDisconnect("socket closed")
            await { factory.bridges.size >= 2 && client.connection.value == CoreConnectionState.CONNECTED }
            val second = factory.bridges.last()
            await { second.observedStates.lastOrNull() == true }

            client.setConnectionsObserved(false)
            await { second.observedStates.lastOrNull() == false }
        } finally {
            client.close()
        }
    }

    @Test
    fun close_doesNotRunNativeBridgeTeardownOnCallerThread() {
        val filesDir = temporaryFolder.newFolder("close-off-main").toPath()
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = filesDir,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L),
            statusIntervalNanos = 1_000_000_000L,
            logCapacity = 4,
        )
        client.connect()
        await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }
        val bridge = factory.bridges.first()
        val caller = Thread.currentThread()
        val gate = CountDownLatch(1)
        bridge.disconnectGate = gate
        try {
            val startedAt = System.nanoTime()
            client.close()
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
            assertTrue("close() must not wait for bridge.disconnect(); took ${elapsedMs}ms", elapsedMs < 1_000L)
            await { bridge.disconnectThreads.isNotEmpty() }
            assertTrue(
                "bridge.disconnect() must run off the calling thread",
                bridge.disconnectThreads.none { it === caller },
            )
        } finally {
            gate.countDown()
        }
        assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
        await { bridge.disconnectCount.get() >= 1 }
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
        val disconnectThreads = CopyOnWriteArrayList<Thread>()
        val closeThreads = CopyOnWriteArrayList<Thread>()
        val observedStates = CopyOnWriteArrayList<Boolean>()

        @Volatile
        var clearLogsFailure: Throwable? = null

        @Volatile
        var disconnectGate: CountDownLatch? = null

        override fun connect() {
            if (notifyConnectedOnConnect) handler.onConnected()
        }

        override fun disconnect() {
            disconnectThreads.add(Thread.currentThread())
            disconnectGate?.await(2, TimeUnit.SECONDS)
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
            clearLogsFailure?.let { throw it }
            clearLogsCount.incrementAndGet()
        }

        override fun setConnectionsObserved(observed: Boolean) {
            observedStates.add(observed)
        }

        override fun close() {
            closeThreads.add(Thread.currentThread())
        }

        fun simulateDisconnect(reason: String) {
            handler.onDisconnected(reason)
        }
    }
}
