package io.github.hoomarck.singboxmd.ui

import android.content.Intent
import io.github.hoomarck.singboxmd.coresync.AndroidSettings
import io.github.hoomarck.singboxmd.coresync.AndroidSettingsStore
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode
import io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset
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
import io.github.hoomarck.singboxmd.net.AppUpdateChecker
import io.github.hoomarck.singboxmd.net.AppUpdateHttpTransport
import io.github.hoomarck.singboxmd.net.AppUpdateInfo
import io.github.hoomarck.singboxmd.net.ChannelIpResult
import io.github.hoomarck.singboxmd.net.ConnectivityChecker
import io.github.hoomarck.singboxmd.net.ConnectivityResult
import io.github.hoomarck.singboxmd.net.ExitIpInfo
import io.github.hoomarck.singboxmd.net.ProxyProbeStatus
import io.github.hoomarck.singboxmd.net.UpdateHttpResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun connectivityMaskedDefaultsTrue_andToggles() {
        val files = temporaryFolder.newFolder("conn-mask").toPath()
        val controller = newController(files, CoreProcessMarker(files, FakeProbe(liveBg)), newClient(files, FakeBridgeFactory()))
        try {
            assertNull(controller.connectivityResult.value)
            assertFalse(controller.connectivityChecking.value)
            assertTrue(controller.connectivityIpMasked.value)
            controller.toggleConnectivityIpMasked()
            assertFalse(controller.connectivityIpMasked.value)
            controller.setConnectivityIpMasked(true)
            assertTrue(controller.connectivityIpMasked.value)
        } finally {
            controller.close()
        }
    }

    @Test
    fun connectivityCheck_ignoresDuplicateClicksWhileInFlight() {
        val files = temporaryFolder.newFolder("conn-duplicate").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        val gate = CompletableDeferred<ConnectivityResult>()
        val calls = AtomicInteger()
        val checker = ConnectivityChecker { coreRunning ->
            calls.incrementAndGet()
            assertFalse("marker is not running, so coreRunning must be false", coreRunning)
            gate.await()
        }
        val controller = newController(
            files,
            marker,
            newClient(files, FakeBridgeFactory()),
            connectivityChecker = checker,
        )
        try {
            controller.checkConnectivity()
            await { calls.get() == 1 && controller.connectivityChecking.value }
            controller.checkConnectivity()
            controller.checkConnectivity()
            assertEquals(1, calls.get())

            val expected = sampleConnectivity(ProxyProbeStatus.CORE_STOPPED)
            gate.complete(expected)
            await { !controller.connectivityChecking.value && controller.connectivityResult.value == expected }
            assertEquals(expected, controller.connectivityResult.value)
        } finally {
            controller.close()
        }
    }

    @Test
    fun stopCore_cancelsInFlightCheck_andResetsProxySidePreservingDirect() {
        val files = temporaryFolder.newFolder("conn-stop-reset").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val firstResult = sampleConnectivity(ProxyProbeStatus.AVAILABLE)
        val gate = CompletableDeferred<ConnectivityResult>()
        var callCount = 0
        var cancelled = false
        val checker = ConnectivityChecker { _ ->
            callCount++
            if (callCount == 1) {
                firstResult
            } else {
                try {
                    gate.await()
                } catch (cancel: CancellationException) {
                    cancelled = true
                    throw cancel
                }
            }
        }
        val controller = newController(
            files,
            marker,
            newClient(files, FakeBridgeFactory()),
            connectivityChecker = checker,
        )
        try {
            controller.checkConnectivity()
            await { controller.connectivityResult.value == firstResult }

            controller.checkConnectivity()
            await { controller.connectivityChecking.value }
            controller.stopCore()
            await {
                !controller.connectivityChecking.value &&
                    controller.connectivityResult.value?.proxyStatus == ProxyProbeStatus.CORE_STOPPED
            }
            await { cancelled }
            val reset = controller.connectivityResult.value!!
            assertEquals(ChannelIpResult.EMPTY, reset.proxy)
            assertEquals(firstResult.direct, reset.direct)
            assertEquals(-1L, reset.googleMs)
            assertEquals(-1L, reset.githubMs)
            assertEquals(-1L, reset.cloudflareMs)

            // Releasing the cancelled probe late must not resurrect stale proxy data.
            gate.complete(firstResult)
            Thread.sleep(50L)
            assertEquals(ProxyProbeStatus.CORE_STOPPED, controller.connectivityResult.value?.proxyStatus)
            assertEquals(ChannelIpResult.EMPTY, controller.connectivityResult.value?.proxy)
        } finally {
            controller.close()
        }
    }

    @Test
    fun revokeAbandonResetsProxyResult_withoutExtraVpnConsentProbe() {
        val files = temporaryFolder.newFolder("conn-revoke-reset").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val result = sampleConnectivity(ProxyProbeStatus.AVAILABLE)
        val runtime = FakeRuntimeBridge()
        val controller = newController(
            files,
            marker,
            newClient(files, FakeBridgeFactory(), runtime),
            connectivityChecker = ConnectivityChecker { result },
        )
        try {
            controller.checkConnectivity()
            await { controller.connectivityResult.value == result }

            marker.clear()
            controller.onForeground()
            await {
                controller.connectivityResult.value?.proxyStatus == ProxyProbeStatus.CORE_STOPPED
            }
            val reset = controller.connectivityResult.value!!
            assertEquals(ChannelIpResult.EMPTY, reset.proxy)
            assertEquals(result.direct, reset.direct)
            assertEquals(0, runtime.vpnConsentIntentCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun autoConnectivityCheck_runsOnceAfterConnectedWhileForeground() {
        val files = temporaryFolder.newFolder("conn-auto").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val calls = AtomicInteger()
        val result = sampleConnectivity(ProxyProbeStatus.CORE_STOPPED)
        val controller = newController(
            files,
            marker,
            newClient(files, FakeBridgeFactory()),
            runBackgroundInit = true,
            connectivityChecker = ConnectivityChecker {
                calls.incrementAndGet()
                result
            },
            connectivityAutoDelayMs = 40L,
        )
        try {
            controller.onForeground()
            await { calls.get() == 1 && controller.connectivityResult.value == result }
            Thread.sleep(150L)
            assertEquals("auto check must not poll repeatedly", 1, calls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun enableLocalProxyAndReload_persistsReloadsAndRechecksOnce() {
        val files = temporaryFolder.newFolder("conn-enable-proxy").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val calls = AtomicInteger()
        val runtime = FakeRuntimeBridge()
        val controller = newController(
            files,
            marker,
            newClient(files, FakeBridgeFactory(), runtime),
            runBackgroundInit = true,
            connectivityChecker = ConnectivityChecker {
                calls.incrementAndGet()
                sampleConnectivity(ProxyProbeStatus.AVAILABLE)
            },
            connectivityAutoDelayMs = 60_000L,
        )
        try {
            controller.onForeground()
            Files.write(
                files.resolve("running_config.json"),
                """{"inbounds":[{"type":"mixed","listen":"127.0.0.1","listen_port":7890}]}"""
                    .toByteArray(Charsets.UTF_8),
            )
            assertFalse(controller.android.value.localProxyEnabled)
            controller.enableLocalProxyAndReload()
            assertTrue(controller.android.value.localProxyEnabled)
            await {
                AndroidSettingsStore(files).load().localProxyEnabled &&
                    runtime.reloadCalls.get() == 1
            }
            await(timeoutMs = 4_000L) { calls.get() == 1 }
            assertEquals(1, calls.get())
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

    @Test
    fun saveMixin_rejectsInvalidJsoncAndOversizeWithoutTouchingDisk() {
        runBlocking {
            val files = temporaryFolder.newFolder("save-mixin-invalid").toPath()
            val marker = CoreProcessMarker(files, FakeProbe(liveBg))
            val controller = newController(files, marker, newClient(files, FakeBridgeFactory()))
            try {
                val original = "{\n  // disk baseline\n  \"outbounds\": []\n}\n"
                Files.write(files.resolve("mixin_pre.json"), original.toByteArray(Charsets.UTF_8))

                val syntax = controller.saveMixin(MixinKind.PRE, "{\"outbounds\": [}")
                assertTrue("malformed JSONC must fail validation", syntax.isFailure)
                assertTrue(syntax.exceptionOrNull()?.message?.isNotBlank() == true)
                assertEquals(
                    original,
                    Files.readAllBytes(files.resolve("mixin_pre.json")).toString(Charsets.UTF_8),
                )
                assertFalse(Files.exists(files.resolve("app_settings.json")))

                val arrayRoot = controller.saveMixin(MixinKind.POST, "[1, 2, 3]")
                assertTrue(arrayRoot.isFailure)
                assertTrue(arrayRoot.exceptionOrNull()?.message?.contains("根节点必须是 JSON 对象") == true)
                assertFalse(
                    "invalid root must not create mixin_post.json",
                    Files.exists(files.resolve("mixin_post.json")),
                )

                val oversize = "{\"a\":\"" + "x".repeat(MixinEditorValidator.MAX_MIXIN_BYTES) + "\"}"
                val tooBig = controller.saveMixin(MixinKind.PRE, oversize)
                assertTrue(tooBig.isFailure)
                assertTrue(tooBig.exceptionOrNull()?.message?.contains("2 MB") == true)
                assertEquals(
                    original,
                    Files.readAllBytes(files.resolve("mixin_pre.json")).toString(Charsets.UTF_8),
                )
            } finally {
                controller.close()
            }
        }
    }

    @Test
    fun saveMixin_switchOffWhileRunning_writesVerbatimKeepsSwitchOffAndNeedsNoReload() {
        runBlocking {
            val files = temporaryFolder.newFolder("save-mixin-disabled").toPath()
            val marker = CoreProcessMarker(files, FakeProbe(liveBg))
            marker.markRunning(4321)
            val controller = newController(files, marker, newClient(files, FakeBridgeFactory()))
            try {
                assertTrue(controller.running.value)
                assertFalse(controller.shared.value.enablePreMixin)
                val edited = "{\n" +
                    "  // keep this note\n" +
                    "  \"outbounds\": [\n" +
                    "    { \"type\": \"direct\", \"tag\": \"copied\" },\n" +
                    "  ],\n" +
                    "  \"log\": { \"level\": \"debug\" },\n" +
                    "}\n"

                val saved = controller.saveMixin(MixinKind.PRE, edited)

                assertTrue(saved.isSuccess)
                assertEquals("disabled Mixin needs no hot reload", false, saved.getOrNull())
                assertEquals(
                    "valid JSONC must be written verbatim with comments and trailing commas",
                    edited,
                    Files.readAllBytes(files.resolve("mixin_pre.json")).toString(Charsets.UTF_8),
                )
                assertFalse("saveMixin must never flip the Mixin switch", controller.shared.value.enablePreMixin)
                assertFalse(controller.reloadNeeded.value)
                assertFalse("saveMixin must not touch shared settings", Files.exists(files.resolve("app_settings.json")))
            } finally {
                controller.close()
            }
        }
    }

    @Test
    fun saveMixin_enabledWhileRunning_reportsReloadNeedAndBlankContentDoesNot() {
        runBlocking {
            val files = temporaryFolder.newFolder("save-mixin-enabled").toPath()
            Files.write(
                files.resolve("app_settings.json"),
                """{"EnablePreMixin":true}""".toByteArray(Charsets.UTF_8),
            )
            val marker = CoreProcessMarker(files, FakeProbe(liveBg))
            marker.markRunning(4321)
            val runtime = FakeRuntimeBridge()
            val controller = newController(files, marker, newClient(files, FakeBridgeFactory(), runtime))
            try {
                assertTrue(controller.running.value)
                assertTrue(controller.shared.value.enablePreMixin)
                val finalText = "{\n" +
                    "  // keep this note\n" +
                    "  \"outbounds\": [\n" +
                    "    { \"type\": \"direct\", \"tag\": \"copied\" },\n" +
                    "  ],\n" +
                    "  \"log\": { \"level\": \"info\" },\n" +
                    "}\n// trailing comment stays\n"

                val saved = controller.saveMixin(MixinKind.PRE, finalText)

                assertTrue(saved.isSuccess)
                assertEquals("enabled Mixin with a running VPN needs a hot reload", true, saved.getOrNull())
                assertTrue(controller.reloadNeeded.value)
                val onDisk = Files.readAllBytes(files.resolve("mixin_pre.json")).toString(Charsets.UTF_8)
                assertEquals("edited text and comments must be written verbatim", finalText, onDisk)
                assertTrue(onDisk.contains("// keep this note"))
                assertTrue(onDisk.contains("// trailing comment stays"))
                assertTrue(controller.shared.value.enablePreMixin)

                // Blank content merges no fields, so it saves without requesting a reload.
                val blank = controller.saveMixin(MixinKind.PRE, "   \n")
                assertTrue(blank.isSuccess)
                assertEquals(false, blank.getOrNull())
                assertEquals("   \n", Files.readAllBytes(files.resolve("mixin_pre.json")).toString(Charsets.UTF_8))
            } finally {
                controller.close()
            }
        }
    }

    @Test
    fun commitPerAppProxy_whenRunning_persistsAndroidOnlyAndRequestsCoreReload() {
        val files = temporaryFolder.newFolder("per-app-save-running").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val runtime = FakeRuntimeBridge()
        val controller = newController(files, marker, newClient(files, FakeBridgeFactory(), runtime))
        try {
            assertTrue(controller.running.value)
            val outcome = CompletableDeferred<Pair<Boolean, Boolean>>()
            controller.commitPerAppProxy(
                mode = PerAppProxyMode.ALLOW,
                packages = listOf("com.example.chat", " com.example.browser ", "com.example.chat", ""),
            ) { saved, wasRunning -> outcome.complete(saved to wasRunning) }
            await { outcome.isCompleted }
            assertEquals(true to true, runBlocking { outcome.await() })

            val stored = AndroidSettingsStore(files).load()
            assertEquals(PerAppProxyMode.ALLOW, stored.perAppProxyMode)
            assertEquals(setOf("com.example.chat", "com.example.browser"), stored.perAppProxyPackages)
            await { runtime.reloadCalls.get() == 1 }
            assertEquals("running core must be reloaded to apply per-app rules", 1, runtime.reloadCalls.get())
            assertFalse(controller.reloadNeeded.value)
            assertFalse("per-app commit must never touch shared app_settings.json", Files.exists(files.resolve("app_settings.json")))
        } finally {
            controller.close()
        }
    }

    @Test
    fun commitPerAppProxy_whenStopped_persistsWithoutReloadingCore() {
        val files = temporaryFolder.newFolder("per-app-save-stopped").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        val runtime = FakeRuntimeBridge()
        val controller = newController(files, marker, newClient(files, FakeBridgeFactory(), runtime))
        try {
            assertFalse(controller.running.value)
            val outcome = CompletableDeferred<Pair<Boolean, Boolean>>()
            controller.commitPerAppProxy(
                mode = PerAppProxyMode.DISALLOW,
                packages = listOf("com.example.bank"),
            ) { saved, wasRunning -> outcome.complete(saved to wasRunning) }
            await { outcome.isCompleted }
            assertEquals(true to false, runBlocking { outcome.await() })

            val stored = AndroidSettingsStore(files).load()
            assertEquals(PerAppProxyMode.DISALLOW, stored.perAppProxyMode)
            assertEquals(setOf("com.example.bank"), stored.perAppProxyPackages)
            assertEquals("stopped core must not be reloaded", 0, runtime.reloadCalls.get())
            assertFalse(controller.reloadNeeded.value)
        } finally {
            controller.close()
        }
    }

    @Test
    fun themeSeedAndCustomColor_persistWithoutTouchingSharedOrReloadingCore() {
        val files = temporaryFolder.newFolder("theme-seed-save").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val runtime = FakeRuntimeBridge()
        val controller = newController(files, marker, newClient(files, FakeBridgeFactory(), runtime))
        try {
            controller.setThemeSeed(ThemeSeedPreset.BLUE)
            await { controller.android.value.themeSeed == ThemeSeedPreset.BLUE && AndroidSettingsStore(files).load().themeSeed == ThemeSeedPreset.BLUE }
            controller.setCustomThemeColor(" #12ab34 ")
            await { AndroidSettingsStore(files).load().customThemeColor == "#12AB34" }
            val stored = AndroidSettingsStore(files).load()
            assertEquals(ThemeSeedPreset.BLUE, stored.themeSeed)
            assertEquals("#12AB34", stored.customThemeColor)
            controller.setCustomThemeColor("invalid")
            await { AndroidSettingsStore(files).load().customThemeColor == ThemeSeedPreset.DEFAULT_CUSTOM_HEX }
            controller.setThemeSeed("bogus")
            await { AndroidSettingsStore(files).load().themeSeed == ThemeSeedPreset.PURPLE }
            assertEquals(0, runtime.reloadCalls.get())
            assertFalse(Files.exists(files.resolve("app_settings.json")))
        } finally {
            controller.close()
        }
    }

    @Test
    fun autoCheckAppUpdate_defaultsTrue_andPersistsWithoutSharedWriteOrCoreReload() {
        val files = temporaryFolder.newFolder("auto-update-persist").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        marker.markRunning(4321)
        val runtime = FakeRuntimeBridge()
        val controller = newController(files, marker, newClient(files, FakeBridgeFactory(), runtime))
        try {
            assertTrue("new controller default must be enabled", controller.android.value.autoCheckAppUpdate)
            controller.setAutoCheckAppUpdate(false)
            await { !controller.android.value.autoCheckAppUpdate && !AndroidSettingsStore(files).load().autoCheckAppUpdate }
            assertFalse(AndroidSettingsStore(files).load().autoCheckAppUpdate)

            controller.setAutoCheckAppUpdate(true)
            await { controller.android.value.autoCheckAppUpdate && AndroidSettingsStore(files).load().autoCheckAppUpdate }
            assertTrue(AndroidSettingsStore(files).load().autoCheckAppUpdate)
            assertEquals("update pref must not reload the core", 0, runtime.reloadCalls.get())
            assertFalse("update pref must never create/touch shared app_settings.json", Files.exists(files.resolve("app_settings.json")))
        } finally {
            controller.close()
        }
    }

    @Test
    fun autoCheckAppUpdate_whenDisabled_doesNotRunOnInitOrForeground() {
        val files = temporaryFolder.newFolder("auto-update-disabled").toPath()
        AndroidSettingsStore(files).save(AndroidSettings(autoCheckAppUpdate = false))
        val calls = AtomicInteger()
        val checker = AppUpdateChecker(AppUpdateHttpTransport {
            calls.incrementAndGet()
            UpdateHttpResponse(404, "")
        })
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        val controller = newController(
            files,
            marker,
            newClient(files, FakeBridgeFactory()),
            runBackgroundInit = true,
            updateChecker = checker,
        )
        try {
            Thread.sleep(120L)
            assertEquals("disabled preference must not auto-check from init", 0, calls.get())
            AndroidSettingsStore(files).save(AndroidSettings(autoCheckAppUpdate = false, tunMtu = 1400))
            controller.onForeground()
            await { controller.android.value.tunMtu == 1400 }
            Thread.sleep(120L)
            assertEquals("disabled preference must not auto-check from foreground", 0, calls.get())
            assertNull(controller.availableUpdate.value)
            assertNull(controller.updateDialog.value)
            assertFalse(controller.updateChecking.value)
        } finally {
            controller.close()
        }
    }

    @Test
    fun autoCheckAppUpdate_enabled_runsOncePerSessionAndManualCheckCanRePrompt() {
        val files = temporaryFolder.newFolder("auto-update-once").toPath()
        val calls = AtomicInteger()
        val payload = """{"tag_name":"v1.2.0","html_url":"https://example.test/releases/v1.2.0","body":"Notes","published_at":"2026-12-28T00:00:00Z"}"""
        val checker = AppUpdateChecker(AppUpdateHttpTransport {
            calls.incrementAndGet()
            UpdateHttpResponse(200, payload)
        })
        val marker = CoreProcessMarker(files, FakeProbe(liveBg))
        val runtime = FakeRuntimeBridge()
        val controller = newController(
            files,
            marker,
            newClient(files, FakeBridgeFactory(), runtime),
            runBackgroundInit = true,
            updateChecker = checker,
            appVersion = "1.0.0",
        )
        try {
            await {
                calls.get() == 1 && !controller.updateChecking.value &&
                    controller.availableUpdate.value != null && controller.updateDialog.value != null
            }
            val expected = AppUpdateInfo(
                latestVersion = "1.2.0",
                releaseUrl = "https://example.test/releases/v1.2.0",
                releaseNotes = "Notes",
                publishedAt = "2026-12-28T00:00:00Z",
            )
            assertEquals(expected, controller.availableUpdate.value)
            assertEquals(expected, controller.updateDialog.value)

            controller.dismissUpdateDialog()
            assertNull("Later dismisses the global prompt", controller.updateDialog.value)
            assertEquals("update card data stays available after Later", expected, controller.availableUpdate.value)

            AndroidSettingsStore(files).save(AndroidSettings(tunMtu = 1400))
            controller.onForeground()
            await { controller.android.value.tunMtu == 1400 }
            Thread.sleep(120L)
            assertEquals("automatic check must run at most once per session", 1, calls.get())
            assertNull("ignored version must not re-prompt automatically", controller.updateDialog.value)

            controller.checkForAppUpdate()
            await { calls.get() == 2 && !controller.updateChecking.value && controller.updateDialog.value != null }
            assertEquals(expected, controller.availableUpdate.value)
            assertEquals("manual check shows the update prompt even after Later", expected, controller.updateDialog.value)
            assertEquals(0, runtime.reloadCalls.get())
        } finally {
            controller.close()
        }
    }

    private fun newController(
        files: Path,
        marker: CoreProcessMarker,
        client: LibboxClient,
        runBackgroundInit: Boolean = false,
        connectivityChecker: ConnectivityChecker? = null,
        connectivityAutoDelayMs: Long = 1_200L,
        updateChecker: AppUpdateChecker? = null,
        appVersion: String = "1.0.0",
    ): AppController {
        val effectiveUpdateChecker = updateChecker ?: AppUpdateChecker(AppUpdateHttpTransport {
            UpdateHttpResponse(404, "")
        })
        return if (connectivityChecker == null) {
            AppController(
                appContext = null,
                coreDirectory = files,
                marker = marker,
                client = client,
                runBackgroundInit = runBackgroundInit,
                connectivityAutoDelayMs = connectivityAutoDelayMs,
                updateChecker = effectiveUpdateChecker,
                appVersion = appVersion,
            )
        } else {
            AppController(
                appContext = null,
                coreDirectory = files,
                marker = marker,
                client = client,
                runBackgroundInit = runBackgroundInit,
                connectivityChecker = connectivityChecker,
                connectivityAutoDelayMs = connectivityAutoDelayMs,
                updateChecker = effectiveUpdateChecker,
                appVersion = appVersion,
            )
        }
    }

    private fun sampleConnectivity(status: ProxyProbeStatus): ConnectivityResult = ConnectivityResult(
        direct = ChannelIpResult(
            ipv4 = ExitIpInfo("203.0.113.1", "中国 山东 济南", "电信"),
            ipv6 = ExitIpInfo("240e:3b0::1", "中国 山东 济南", "电信"),
        ),
        proxy = if (status == ProxyProbeStatus.AVAILABLE) {
            ChannelIpResult(ipv4 = ExitIpInfo("198.51.100.1", "United States", "Example ISP"))
        } else {
            ChannelIpResult.EMPTY
        },
        googleMs = 120L,
        githubMs = 240L,
        cloudflareMs = 80L,
        proxyStatus = status,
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
        val reloadCalls = AtomicInteger()
        override fun ensureNativeReady() = Unit
        override fun nativeVersion(): String = "1.14.10-test"
        override fun vpnConsentIntent(): Intent? {
            vpnConsentIntentCalls.incrementAndGet()
            return null
        }
        override fun startCoreService() = Unit
        override fun stopCoreService() = Unit
        override fun reloadCoreService() {
            reloadCalls.incrementAndGet()
        }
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
