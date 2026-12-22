package io.github.hoomarck.singboxmd.ui

import android.content.Intent
import io.github.hoomarck.singboxmd.coresync.AndroidSettings
import io.github.hoomarck.singboxmd.coresync.AndroidSettingsStore
import io.github.hoomarck.singboxmd.ipc.BoxRuntimeBridge
import io.github.hoomarck.singboxmd.ipc.CommandBridge
import io.github.hoomarck.singboxmd.ipc.CommandBridgeFactory
import io.github.hoomarck.singboxmd.ipc.CommandBridgeHandler
import io.github.hoomarck.singboxmd.ipc.ConnectionSnapshot
import io.github.hoomarck.singboxmd.ipc.CoreConnectionState
import io.github.hoomarck.singboxmd.ipc.CoreProcessMarker
import io.github.hoomarck.singboxmd.ipc.CoreStatusSnapshot
import io.github.hoomarck.singboxmd.ipc.LibboxClient
import io.github.hoomarck.singboxmd.ipc.ProcessInfoSnapshot
import io.github.hoomarck.singboxmd.ipc.ProcessProbe
import io.github.hoomarck.singboxmd.ipc.ProcessSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class AppControllerTest {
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

    @Test
    fun onForegroundAfterExternalRevoke_abandonsSessionWithoutVpnConsentProbe() {
        val files = temporaryFolder.newFolder("revoke-foreground").toPath()
        val probe = FakeProbe(liveBg)
        val marker = CoreProcessMarker(files, probe)
        marker.markRunning(4321)
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = newClient(files, factory, runtime)
        val controller = newController(files, marker, client)
        try {
            client.connect()
            await { client.connection.value == CoreConnectionState.CONNECTED }
            val bridge = factory.bridges.single()
            bridge.handler.onStatus(CoreStatusSnapshot(memoryBytes = 8_388_608L, trafficAvailable = true, uplinkBytesPerSecond = 4096L))
            bridge.handler.onConnections(listOf(sampleConnection()))
            assertTrue(controller.running.value)
            assertEquals(8_388_608L, client.status.value.memoryBytes)
            assertEquals(1, client.connections.value.size)

            // onRevoke() synchronously clears the marker; IPC may still look CONNECTED.
            marker.clear()
            controller.onForeground()

            assertFalse("foreground resume must immediately drop a revoked session", controller.running.value)
            assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
            assertEquals(CoreStatusSnapshot(), client.status.value)
            assertTrue("active connections must be cleared with the stale tunnel", client.connections.value.isEmpty())
            assertFalse(marker.isRunning())
            assertEquals("foreground resume must never probe VPN consent", 0, runtime.vpnConsentIntentCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun foregroundPoll_markerDisappears_abandonsSessionWithoutVpnConsentProbe() {
        val files = temporaryFolder.newFolder("revoke-poll").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = newClient(files, factory, runtime)
        val controller = newController(files, marker, client)
        try {
            client.connect()
            await { client.connection.value == CoreConnectionState.CONNECTED }
            val bridge = factory.bridges.single()
            bridge.handler.onStatus(CoreStatusSnapshot(memoryBytes = 4_194_304L, trafficAvailable = true))
            bridge.handler.onConnections(listOf(sampleConnection()))
            assertTrue(controller.running.value)
            assertTrue(marker.isRunning())

            // Use the settings reload as a deterministic completion signal for onForeground's check.
            AndroidSettingsStore(files).save(AndroidSettings(tunMtu = 1500))
            controller.onForeground()
            await { controller.android.value.tunMtu == 1500 }
            assertTrue(controller.running.value)

            // Other VPN takes over: onRevoke clears only the marker; this tick must tear down IPC.
            marker.clear()
            controller.pollVpnStateOnce()

            assertFalse(controller.running.value)
            assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
            assertEquals(CoreStatusSnapshot(), client.status.value)
            assertTrue(client.connections.value.isEmpty())
            assertEquals("foreground polling must never probe VPN consent", 0, runtime.vpnConsentIntentCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun clientDisconnectedWithoutMarker_abandonsSessionWithoutVpnConsentProbe() {
        val files = temporaryFolder.newFolder("revoke-collector").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = newClient(files, factory, runtime)
        val controller = newController(files, marker, client, runBackgroundInit = true)
        try {
            client.connect()
            await { client.connection.value == CoreConnectionState.CONNECTED }
            val bridge = factory.bridges.single()
            bridge.handler.onStatus(CoreStatusSnapshot(memoryBytes = 1_048_576L, trafficAvailable = true))
            bridge.handler.onConnections(listOf(sampleConnection()))
            assertTrue(controller.running.value)

            marker.clear()
            // The IPC channel sees DISCONNECTED while the read-only marker is already gone.
            client.disconnect()
            await { !controller.running.value }

            assertFalse(controller.running.value)
            assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
            assertEquals(CoreStatusSnapshot(), client.status.value)
            assertTrue(client.connections.value.isEmpty())
            assertEquals("connection-state handling must never probe VPN consent", 0, runtime.vpnConsentIntentCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun background_doesNotPollMarker_andOnForegroundAbandonsWithoutProbe() {
        val files = temporaryFolder.newFolder("no-background-poll").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = newClient(files, factory, runtime)
        val controller = newController(files, marker, client)
        try {
            client.connect()
            await { client.connection.value == CoreConnectionState.CONNECTED }
            val bridge = factory.bridges.single()
            bridge.handler.onStatus(CoreStatusSnapshot(memoryBytes = 2_097_152L, trafficAvailable = true))
            assertTrue(controller.running.value)

            controller.onForeground()
            assertTrue(controller.running.value)
            controller.onBackground()
            marker.clear()

            // Backgrounded controller must not poll or reconcile stale running UI.
            controller.pollVpnStateOnce()
            assertTrue("poll must be a no-op outside the foreground", controller.running.value)

            controller.onForeground()
            assertFalse(controller.running.value)
            assertEquals(CoreConnectionState.DISCONNECTED, client.connection.value)
            assertEquals(CoreStatusSnapshot(), client.status.value)
            assertTrue(client.connections.value.isEmpty())
            assertEquals(0, runtime.vpnConsentIntentCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun manualStartCore_keepsSingleConsentCheck() {
        val files = temporaryFolder.newFolder("manual-start-consent").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        val runtime = FakeRuntimeBridge()
        val client = newClient(files, FakeBridgeFactory(), runtime)
        val controller = newController(files, marker, client)
        try {
            assertTrue(controller.startCore())
            assertEquals(1, runtime.vpnConsentIntentCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun saveWebDav_persistsInAndroidSettings_andReloadsIntoFreshController() {
        val files = temporaryFolder.newFolder("webdav-controller").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        val first = newController(files, marker, newClient(files, FakeBridgeFactory()))
        try {
            first.saveWebDav("  https://dav.example.test/backups/  ", "alice", "synthetic-secret")
            assertEquals("https://dav.example.test/backups/", first.android.value.webDavUrl)
            assertEquals("alice", first.android.value.webDavUsername)
            assertEquals("synthetic-secret", first.android.value.webDavPassword)
            await {
                val disk = AndroidSettingsStore(files).load()
                disk.webDavUrl == "https://dav.example.test/backups/" &&
                    disk.webDavUsername == "alice" &&
                    disk.webDavPassword == "synthetic-secret"
            }
            assertFalse(Files.exists(files.resolve("app_settings.json")))
        } finally {
            first.close()
        }

        // A new controller has no in-memory state; values must come from android_settings.json.
        val restarted = newController(files, CoreProcessMarker(files, FakeProbe(liveBg)), newClient(files, FakeBridgeFactory()))
        try {
            assertEquals("https://dav.example.test/backups/", restarted.android.value.webDavUrl)
            assertEquals("alice", restarted.android.value.webDavUsername)
            assertEquals("synthetic-secret", restarted.android.value.webDavPassword)
        } finally {
            restarted.close()
        }
    }

    @Test
    fun testWebDavSuccess_updatesLocalAndroidState_andPersistsEndpoint() {
        val files = temporaryFolder.newFolder("webdav-test-save").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        val controller = newController(files, marker, newClient(files, FakeBridgeFactory()))
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val responder = Thread {
            try {
                server.soTimeout = 5_000
                server.accept().use { socket ->
                    socket.soTimeout = 2_000
                    val input = socket.getInputStream()
                    // Consume the HEAD request headers so the client can read our response.
                    var matched = 0
                    while (matched < 4) {
                        val byte = input.read()
                        if (byte < 0) break
                        matched = when {
                            byte == '\r'.code && (matched == 0 || matched == 2) -> matched + 1
                            byte == '\n'.code && (matched == 1 || matched == 3) -> matched + 1
                            byte == '\r'.code && matched == 2 -> 3
                            else -> 0
                        }
                    }
                    val response = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().apply {
                        write(response.toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                }
            } catch (_: Exception) {
                // Best-effort local stub; assertions below fail if the save did not happen.
            } finally {
                runCatching { server.close() }
            }
        }.apply {
            isDaemon = true
            start()
        }
        try {
            val endpointUrl = "http://127.0.0.1:$port/dav"
            controller.testWebDav(endpointUrl, "bob", "probe-secret")
            await {
                val current = controller.android.value
                current.webDavUrl == endpointUrl &&
                    current.webDavUsername == "bob" &&
                    current.webDavPassword == "probe-secret" &&
                    AndroidSettingsStore(files).load().webDavUsername == "bob"
            }
            val persisted = AndroidSettingsStore(files).load()
            assertEquals(endpointUrl, persisted.webDavUrl)
            assertEquals("bob", persisted.webDavUsername)
            assertEquals("probe-secret", persisted.webDavPassword)
            assertFalse(Files.exists(files.resolve("app_settings.json")))
            responder.join(2_000L)
        } finally {
            runCatching { server.close() }
            controller.close()
        }
    }

    private fun newController(
        files: Path,
        marker: CoreProcessMarker,
        client: LibboxClient,
        runBackgroundInit: Boolean = false,
    ): AppController = AppController(
        appContext = null,
        coreDirectory = files,
        marker = marker,
        client = client,
        runBackgroundInit = runBackgroundInit,
    )

    private fun newClient(
        files: Path,
        factory: FakeBridgeFactory,
        runtime: FakeRuntimeBridge = FakeRuntimeBridge(),
    ): LibboxClient =
        LibboxClient(
            filesDir = files,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(20L),
            statusIntervalNanos = 1_000L,
            logCapacity = 8,
        )

    private fun await(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (!condition()) {
            if (System.nanoTime() > deadline) throw AssertionError("Timed out waiting for AppController state")
            Thread.sleep(10L)
        }
    }

    private fun sampleConnection(): ConnectionSnapshot = ConnectionSnapshot(
        id = "c1",
        inbound = "tun-in",
        inboundType = "tun",
        ipVersion = 4,
        network = "tcp",
        source = "172.19.0.1:1234",
        destination = "example.invalid:443",
        displayDestination = "example.invalid:443",
        domain = "example.invalid",
        protocol = "tls",
        user = "",
        fromOutbound = "",
        createdAt = 1L,
        closedAt = 0L,
        uplink = 10L,
        downlink = 20L,
        uplinkTotal = 10L,
        downlinkTotal = 20L,
        rule = "rule_set",
        outbound = "节点选择",
        outboundType = "selector",
        chains = listOf("节点选择", "日本 01"),
        process = ProcessInfoSnapshot(100L, 10123, "com.example.app", "", listOf("com.example.app")),
    )

    private class FakeRuntimeBridge : BoxRuntimeBridge {
        val vpnConsentIntentCalls = AtomicInteger()
        override fun ensureNativeReady() = Unit
        override fun nativeVersion(): String = "1.14.10-test"
        override fun vpnConsentIntent(): Intent? {
            vpnConsentIntentCalls.incrementAndGet()
            return null
        }
        override fun startCoreService() = Unit
        override fun stopCoreService() = Unit
        override fun reloadCoreService() = Unit
    }

    private class FakeBridgeFactory : CommandBridgeFactory {
        val bridges = CopyOnWriteArrayList<FakeCommandBridge>()
        override fun create(handler: CommandBridgeHandler, statusIntervalNanos: Long): CommandBridge =
            FakeCommandBridge(handler).also { bridges.add(it) }
    }

    private class FakeCommandBridge(val handler: CommandBridgeHandler) : CommandBridge {
        override fun connect() = handler.onConnected()
        override fun disconnect() = Unit
        override fun setClashMode(mode: String) = Unit
        override fun selectOutbound(groupTag: String, itemTag: String) = Unit
        override fun urlTest(groupTag: String) = Unit
        override fun closeConnection(connectionId: String) = Unit
        override fun closeConnections() = Unit
        override fun clearLogs() = Unit
        override fun close() = Unit
    }
}
