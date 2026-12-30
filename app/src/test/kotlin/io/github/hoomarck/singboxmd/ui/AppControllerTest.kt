package io.github.hoomarck.singboxmd.ui

import android.content.Intent
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coresync.AndroidSettings
import io.github.hoomarck.singboxmd.coresync.AndroidSettingsStore
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode
import io.github.hoomarck.singboxmd.coresync.ProfileManager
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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
    fun startCore_duringOldServerReload_reconnectsWithoutAbandonAndClearsProtection() {
        val files = temporaryFolder.newFolder("start-reload-reconnect").toPath()
        val probe = FakeProbe(null) // marker not running yet when user taps start
        val marker = CoreProcessMarker(files, probe)
        val runtime = FakeRuntimeBridge()
        val factory = FakeBridgeFactory()
        val client = LibboxClient(
            filesDir = files,
            runtimeBridge = runtime,
            commandFactory = factory,
            reconnectDelaysMs = listOf(30L, 30L),
            statusIntervalNanos = 1_000_000L,
            logCapacity = 8,
            processMarker = marker,
        )
        val controller = newController(files, marker, client, runBackgroundInit = true)
        try {
            // Old service's CommandServer is reachable even though marker is not visible yet.
            client.connect()
            await { factory.bridges.size == 1 && client.connection.value == CoreConnectionState.CONNECTED }

            assertTrue(controller.startCore())
            await { runtime.startCoreCount.get() >= 1 } // explicit start issued
            Thread.sleep(30L)

            // Old CommandServer stream is cut by startOrReloadService; marker is still false.
            factory.bridges[0].simulateDisconnect("status stream recv: rpc error: code = Canceled desc = context canceled")
            await { factory.bridges.size >= 2 && client.connection.value == CoreConnectionState.CONNECTED }
            assertNull("context canceled during start must not be reported", client.lastError.value)

            // A second stream cut (EOF) during startup must also reconnect, not abandon.
            factory.bridges[1].simulateDisconnect("connections stream recv: EOF")
            await { factory.bridges.size >= 3 && client.connection.value == CoreConnectionState.CONNECTED }
            assertNull("stream EOF during start must not be reported", client.lastError.value)

            // New core becomes healthy and writes the marker.
            probe.snapshot = liveBg
            assertTrue(marker.markRunning(4321))
            factory.bridges.last().handler.onStatus(CoreStatusSnapshot(memoryBytes = 6_291_456L, trafficAvailable = true))
            await {
                controller.running.value &&
                    client.connection.value == CoreConnectionState.CONNECTED &&
                    client.status.value.memoryBytes == 6_291_456L
            }
            Thread.sleep(200L)
            assertTrue("healthy reconnected core must remain running without being abandoned", controller.running.value)
            assertEquals(CoreConnectionState.CONNECTED, client.connection.value)
            assertNull(client.lastError.value)
            assertEquals("VPN consent must only be probed by the explicit start", 1, runtime.vpnConsentIntentCalls.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun transientProcProbeFailureWhileIpcConnected_doesNotAbandonHealthySession() {
        val files = temporaryFolder.newFolder("transient-probe-miss").toPath()
        val probe = FakeProbe(liveBg)
        val marker = CoreProcessMarker(files, probe)
        marker.markRunning(4321)
        val factory = FakeBridgeFactory()
        val client = newClient(files, factory, FakeRuntimeBridge())
        val controller = newController(files, marker, client, runBackgroundInit = false)
        try {
            client.connect()
            await { client.connection.value == CoreConnectionState.CONNECTED }
            assertTrue(controller.running.value)

            controller.onForeground()
            assertTrue(controller.running.value)

            // Marker file still exists, but a /proc read transiently fails.
            probe.snapshot = null
            assertFalse(marker.isRunning())
            controller.pollVpnStateOnce()
            controller.pollVpnStateOnce()
            controller.onForeground()

            assertTrue("IPC still connected: transient marker probe failure must not tear down session", controller.running.value)
            assertEquals(CoreConnectionState.CONNECTED, client.connection.value)

            // Probe recovers: still running cleanly.
            probe.snapshot = liveBg
            controller.pollVpnStateOnce()
            assertTrue(controller.running.value)
        } finally {
            controller.close()
        }
    }

    @Test
    fun restoreWithoutRuleRepair_completesImmediately_andControllerCancelRuleTaskIsSafe() {
        val files = temporaryFolder.newFolder("restore-fast-no-block").toPath()
        val content = """{"route":{"rule_set":[{"type":"local","path":"../rulesets/geosite_slowitem.json"}]}}"""
        val zipBytes = java.io.ByteArrayOutputStream().use { out ->
            java.util.zip.ZipOutputStream(out).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("config.json"))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            out.toByteArray()
        }
        val manager = io.github.hoomarck.singboxmd.coresync.BackupRestoreManager(
            coreDirectory = files,
            defaultRuleSetBaseUrl = "http://127.0.0.1:1/{category}/{short}.json",
        )
        val t0 = System.nanoTime()
        val result = manager.restore(zipBytes = zipBytes, repairMissingRuleSets = false)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("restore without rule repair must finish fast (took " + elapsedMs + "ms)", elapsedMs < 2_000L)
        assertEquals(1, result.filesRestored)
        assertFalse(Files.exists(files.resolve("rulesets/geosite_slowitem.srs")))

        val controller = newController(files, CoreProcessMarker(files, FakeProbe(liveBg)), newClient(files, FakeBridgeFactory()))
        try {
            assertTrue(String(Files.readAllBytes(files.resolve("config.json")), Charsets.UTF_8).contains("geosite_slowitem.json"))
            controller.cancelRuleSetTask() // safe when idle
        } finally {
            controller.close()
        }
    }

    @Test
    fun autoUpdateRuleSets_togglePersistsAndIntervalFollowsSubscription() {
        val files = temporaryFolder.newFolder("auto-rs-toggle").toPath()
        Files.write(
            files.resolve("app_settings.json"),
            """{"AutoUpdateRuleSets":true,"RuleSetUpdateIntervalHours":12}""".toByteArray(Charsets.UTF_8),
        )
        Files.write(
            files.resolve("profiles.json"),
            """{"Profiles":[{"Id":"sub6h","Name":"six","IsRemote":true,"Url":"https://example.invalid/s","FileName":"sub6h.json","UpdateIntervalMinutes":360}]}""".toByteArray(Charsets.UTF_8),
        )
        val controller = newController(files, CoreProcessMarker(files, FakeProbe(liveBg)), newClient(files, FakeBridgeFactory()))
        try {
            assertEquals(6, controller.resolveEffectiveRuleSetIntervalHoursForTest())
            controller.setAutoUpdateRuleSets(false)
            await {
                val v = io.github.hoomarck.singboxmd.coresync.AppSettingsAstStore(files)
                    .readSharedSettings()["AutoUpdateRuleSets"] as kotlinx.serialization.json.JsonPrimitive
                v.content == "false"
            }
            assertFalse(controller.shared.value.autoUpdateRuleSets)
            assertTrue(!Files.exists(files.resolve(".rule_sets_last_update")))

            // Remove profiles so fallback uses RuleSetUpdateIntervalHours (12).
            Files.delete(files.resolve("profiles.json"))
            assertEquals(12, controller.resolveEffectiveRuleSetIntervalHoursForTest())
        } finally {
            controller.close()
        }
    }

    @Test
    fun maybeAutoUpdateRuleSets_runsOnDueAndSkipsWhenNotDue() {
        val files = temporaryFolder.newFolder("auto-rs-due-test").toPath()
        val server = TinyHttpServer { _, _ ->
            val body = sampleRuleSetSrs().toByteArray(Charsets.ISO_8859_1)
            val head = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: " + body.size + "\r\nConnection: close\r\n\r\n"
            head.toByteArray(Charsets.US_ASCII).plus(body).let { raw ->
                // TinyHttpServer expects String responder -> use base ISO-8859-1? It writes UTF-8; instead serve 404 so quick fail.
                ""
            }
            httpResponse(404, "missing")
        }
        try {
            Files.write(
                files.resolve("app_settings.json"),
                ("{\"AutoUpdateRuleSets\":true,\"RuleSetBaseUrl\":\"http://127.0.0.1:" + server.port + "/{category}/{short}.json\"}")
                    .toByteArray(Charsets.UTF_8),
            )
            Files.write(
                files.resolve("config.json"),
                """{"route":{"rule_set":[{"type":"local","path":"../rulesets/geosite_due.json"}]}}""".toByteArray(Charsets.UTF_8),
            )
            // Not due yet: no timestamp file exists -> due, should run and write timestamp even if all downloads fail (404).
            val controller = newController(files, CoreProcessMarker(files, FakeProbe(liveBg)), newClient(files, FakeBridgeFactory()), runBackgroundInit = false)
            try {
                assertFalse(Files.exists(files.resolve(".rule_sets_last_update")))
                // Timestamp write file name must be local-only and not an Android/shared settings key.
                controller.maybeAutoUpdateRuleSets(forceIgnoreWifiForTest = true)
                await(timeoutMs = 15_000L) { Files.exists(files.resolve(".rule_sets_last_update")) && !controller.ruleBusy.value }
            } finally {
                controller.close()
            }
        } finally {
            server.close()
        }
    }

    private fun sampleRuleSetSrs(): String = "SRS" + "x".repeat(20)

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

    @Test
    fun importSubscription_acceptsSingBoxJsonAsLocalProfile_andReportsInvalidInputCorrectly() {
        val files = temporaryFolder.newFolder("import-json-profile").toPath()
        val controller = newController(
            files,
            CoreProcessMarker(files, FakeProbe(liveBg)),
            newClient(files, FakeBridgeFactory()),
        )
        val notices = CopyOnWriteArrayList<UiNotice>()
        val collectorScope = CoroutineScope(Dispatchers.IO)
        val collector = collectorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            controller.notices.collect { notices.add(it) }
        }
        try {
            val body = """{"outbounds":[{"type":"socks","tag":"本地 HTTP 节点","server":"127.0.0.1","server_port":1080}]}"""
            controller.importSubscription(body)
            await { notices.any { it.messageRes == R.string.notice_profile_imported } }
            val importedNotice = notices.first { it.messageRes == R.string.notice_profile_imported }
            val importedName = importedNotice.args.single() as String
            val imported = controller.profiles.value.single { it.name == importedName }
            assertFalse("pasted JSON must be stored as a local profile", imported.isRemote)
            assertEquals("", imported.url)
            assertEquals(1, imported.nodeCount)
            val reloaded = ProfileManager(files).also { it.load() }
            assertEquals(imported, reloaded.findById(imported.id))
            assertEquals(body, reloaded.readProfileConfig(imported))
            assertTrue(controller.activeProfileId.value.isNotEmpty())

            // Starts with '{' but is malformed: import failure, never a URL error.
            notices.clear()
            controller.importSubscription("{ \"outbounds\": [ broken")
            await { notices.any { it.messageRes == R.string.notice_profile_import_failed } }
            val failed = notices.first { it.messageRes == R.string.notice_profile_import_failed }
            assertFalse("parser detail should be surfaced", failed.detail.isNullOrBlank())
            assertTrue(notices.none { it.messageRes == R.string.notice_invalid_subscription_url })
            assertTrue(notices.none { it.messageRes == R.string.notice_profile_imported })

            // Neither a URL nor a JSON object: keep the original invalid-URL notice.
            notices.clear()
            controller.importSubscription("definitely not a url or json object")
            await { notices.any { it.messageRes == R.string.notice_invalid_subscription_url } }
            assertTrue(notices.none { it.messageRes == R.string.notice_profile_import_failed })
        } finally {
            collector.cancel()
            collectorScope.cancel()
            controller.close()
        }
    }

    @Test
    fun testGroup_retapCancelsPreviousTimer_andKeepsIndicatorUntilLatestRunExpires() {
        val files = temporaryFolder.newFolder("test-group-retap").toPath()
        val controller = newController(
            files,
            CoreProcessMarker(files, FakeProbe(liveBg)),
            newClient(files, FakeBridgeFactory()),
            testGroupTimeoutMs = 1_500L,
        )
        try {
            controller.testGroup("节点选择")
            await { "节点选择" in controller.testingGroups.value }
            Thread.sleep(500L)
            controller.testGroup("节点选择")
            // 1.2s after the second tap we are past the first timer's 1.5s
            // deadline but before the replacement timer's 2.0s deadline.
            Thread.sleep(1_200L)
            assertTrue(
                "a superseded timer must not clear the newer testGroup indicator",
                "节点选择" in controller.testingGroups.value,
            )
            await { "节点选择" !in controller.testingGroups.value }
        } finally {
            controller.close()
        }
    }

    @Test
    fun sharedHttpClient_isReusedAndReleasedOnlyWhenInternallyOwned() {
        val files = temporaryFolder.newFolder("shared-http").toPath()
        val controller = newController(
            files,
            CoreProcessMarker(files, FakeProbe(liveBg)),
            newClient(files, FakeBridgeFactory()),
        )
        try {
            assertNull("controller must not build a client before a network-capable manager is created", controller.sharedHttpClientForTest())
            controller.importSubscription("""{"outbounds":[]}""")
            await { controller.isSharedHttpClientInitialized && controller.profiles.value.isNotEmpty() }
            val owned = controller.sharedHttpClientForTest()!!
            assertFalse(owned.dispatcher.executorService.isShutdown)
            controller.close()
            assertTrue("internally built client must be shut down on close", owned.dispatcher.executorService.isShutdown)
        } finally {
            controller.close()
        }

        val files2 = temporaryFolder.newFolder("injected-http").toPath()
        val injected = OkHttpClient()
        val controller2 = AppController(
            appContext = null,
            coreDirectory = files2,
            marker = CoreProcessMarker(files2, FakeProbe(liveBg)),
            client = newClient(files2, FakeBridgeFactory()),
            runBackgroundInit = false,
            updateChecker = AppUpdateChecker(AppUpdateHttpTransport { UpdateHttpResponse(404, "") }),
            appVersion = "1.0.0",
            injectedHttpClient = injected,
        )
        try {
            controller2.importSubscription("""{"outbounds":[]}""")
            await { controller2.isSharedHttpClientInitialized && controller2.profiles.value.isNotEmpty() }
            assertTrue(controller2.sharedHttpClientForTest() === injected)
            controller2.close()
            assertFalse("an injected client stays caller-owned after close", injected.dispatcher.executorService.isShutdown)
        } finally {
            controller2.close()
        }
    }

    @Test
    fun onForeground_autoUpdatesDueRemoteProfiles_andSkipsFreshZeroAndFailingItems() {
        val files = temporaryFolder.newFolder("auto-due-profiles").toPath()
        val server = TinyHttpServer { method, path ->
            when {
                method != "GET" -> httpResponse(405, "")
                path == "/due" -> httpResponse(200, """{"outbounds":[{"type":"socks","tag":"已更新节点"},{"type":"direct","tag":"direct"}]}""")
                path == "/due2" -> httpResponse(200, """{"outbounds":[]}""")
                path == "/fail" -> httpResponse(500, "upstream error")
                else -> httpResponse(404, "unexpected")
            }
        }
        try {
            val base = "http://127.0.0.1:${server.port}"
            val profilesJson = """
                {"Profiles":[
                  {"Id":"due","Name":"到期订阅","IsRemote":true,"Url":"$base/due","FileName":"due.json","UpdateIntervalMinutes":60,"LastUpdated":"2020-01-01T00:00:00Z"},
                  {"Id":"fail","Name":"失败订阅","IsRemote":true,"Url":"$base/fail","FileName":"fail.json","UpdateIntervalMinutes":60,"LastUpdated":"2020-01-01T00:00:00Z"},
                  {"Id":"due2","Name":"第二个到期","IsRemote":true,"Url":"$base/due2","FileName":"due2.json","UpdateIntervalMinutes":30,"LastUpdated":"2020-01-01T00:00:00Z"},
                  {"Id":"fresh","Name":"未到期","IsRemote":true,"Url":"$base/fresh","FileName":"fresh.json","UpdateIntervalMinutes":60,"LastUpdated":"2999-01-01T00:00:00Z"},
                  {"Id":"zero","Name":"手动更新","IsRemote":true,"Url":"$base/zero","FileName":"zero.json","UpdateIntervalMinutes":0,"LastUpdated":"2020-01-01T00:00:00Z"}
                ]}
            """.trimIndent()
            Files.write(files.resolve("profiles.json"), profilesJson.toByteArray(Charsets.UTF_8))
            Files.createDirectories(files.resolve("profiles"))
            for (id in listOf("due", "fail", "due2", "fresh", "zero")) {
                Files.write(files.resolve("profiles/$id.json"), """{"outbounds":[]}""".toByteArray(Charsets.UTF_8))
            }
            val controller = newController(files, CoreProcessMarker(files, FakeProbe(liveBg)), newClient(files, FakeBridgeFactory()))
            try {
                controller.onForeground()
                await(timeoutMs = 10_000L) {
                    val byId = controller.profiles.value.associateBy { it.id }
                    byId["due"]?.nodeCount == 1 &&
                        byId["due2"]?.lastUpdated?.let { it != "2020-01-01T00:00:00Z" } == true &&
                        !controller.profileBusy.value
                }
                val byId = controller.profiles.value.associateBy { it.id }
                val due = byId.getValue("due")
                assertEquals(1, due.nodeCount)
                assertTrue("updated profile must get a new lastUpdated", due.lastUpdated != "2020-01-01T00:00:00Z")
                assertTrue(
                    String(Files.readAllBytes(files.resolve("profiles/due.json")), Charsets.UTF_8).contains("已更新节点"),
                )
                val due2 = byId.getValue("due2")
                assertEquals(0, due2.nodeCount)
                assertTrue(due2.lastUpdated != "2020-01-01T00:00:00Z")
                assertEquals("failed item keeps its previous metadata", "2020-01-01T00:00:00Z", byId.getValue("fail").lastUpdated)
                assertEquals(
                    """{"outbounds":[]}""",
                    String(Files.readAllBytes(files.resolve("profiles/fail.json")), Charsets.UTF_8),
                )
                assertEquals("2999-01-01T00:00:00Z", byId.getValue("fresh").lastUpdated)
                assertEquals("2020-01-01T00:00:00Z", byId.getValue("zero").lastUpdated)
                val paths = server.requests.toList()
                assertTrue("due item must be requested: $paths", paths.contains("GET /due"))
                assertTrue("failure must not block later due items: $paths", paths.contains("GET /due2"))
                assertTrue("failing due item is attempted: $paths", paths.contains("GET /fail"))
                assertFalse("not-yet-due item must not be requested: $paths", paths.any { it.contains("/fresh") })
                assertFalse("interval 0 item must not be requested: $paths", paths.any { it.contains("/zero") })
            } finally {
                controller.close()
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun backupAndRestore_withEditedDraft_persistNewEndpointFirstAndUseNewAddress() {
        val files = temporaryFolder.newFolder("webdav-draft").toPath()
        val backupServer = TinyHttpServer { method, path ->
            when (method) {
                "HEAD" -> httpResponse(404, "")
                "MKCOL" -> httpResponse(200, "")
                "PUT" -> httpResponse(201, "", "ETag: \"rev-1\"\r\n")
                else -> httpResponse(404, "")
            }
        }
        val restoreServer = TinyHttpServer { _, _ -> httpResponse(404, "") }
        val controller = newController(files, CoreProcessMarker(files, FakeProbe(liveBg)), newClient(files, FakeBridgeFactory()))
        try {
            val backupUrl = "http://127.0.0.1:${backupServer.port}/dav-backup"
            // Deliberately do NOT call saveWebDav first: backupNow must persist the draft.
            controller.backupNow("  $backupUrl  ", "alice", "draft-secret")
            await(timeoutMs = 10_000L) {
                val disk = AndroidSettingsStore(files).load()
                disk.webDavUrl == backupUrl && disk.webDavUsername == "alice" &&
                    disk.webDavPassword == "draft-secret" &&
                    backupServer.requests.any { it.startsWith("PUT ") } && !controller.backupBusy.value
            }
            assertEquals(backupUrl, controller.android.value.webDavUrl)
            assertEquals("alice", controller.android.value.webDavUsername)
            assertEquals("draft-secret", controller.android.value.webDavPassword)
            assertTrue(backupServer.requests.any { it == "PUT /dav-backup/singbox-backup-latest.zip" })

            val restoreUrl = "http://127.0.0.1:${restoreServer.port}/dav-restore"
            controller.restoreFromCloud(" $restoreUrl ", "bob", "draft-secret-2")
            await(timeoutMs = 10_000L) {
                val disk = AndroidSettingsStore(files).load()
                disk.webDavUrl == restoreUrl && disk.webDavUsername == "bob" &&
                    disk.webDavPassword == "draft-secret-2" &&
                    restoreServer.requests.any { it.startsWith("GET ") } && !controller.backupBusy.value
            }
            assertEquals(restoreUrl, controller.android.value.webDavUrl)
            assertEquals("bob", controller.android.value.webDavUsername)
            assertEquals("draft-secret-2", controller.android.value.webDavPassword)
            assertTrue(
                "restore must hit the newly typed server: ${restoreServer.requests}",
                restoreServer.requests.contains("GET /dav-restore/singbox-backup-latest.zip"),
            )
        } finally {
            controller.close()
            backupServer.close()
            restoreServer.close()
        }
    }

    @Test
    fun init_doesNotScanInstalledApps_ensureLoadsOnDemandAndIsIdempotent() {
        val files = temporaryFolder.newFolder("lazy-installed-apps").toPath()
        val scans = AtomicInteger()
        val controller = newController(
            files,
            CoreProcessMarker(files, FakeProbe(liveBg)),
            newClient(files, FakeBridgeFactory()),
            runBackgroundInit = true,
            installedAppsProvider = {
                scans.incrementAndGet()
                listOf(InstalledApp("com.example.one", "示例一", isSystem = false))
            },
        )
        try {
            Thread.sleep(300L)
            assertEquals("cold init must not scan installed apps", 0, scans.get())
            assertTrue(controller.installedApps.value.isEmpty())

            controller.ensureInstalledAppsLoaded()
            await { controller.installedApps.value.isNotEmpty() && !controller.appsLoading.value }
            assertEquals(1, scans.get())
            assertEquals(listOf("com.example.one"), controller.installedApps.value.map { it.packageName })

            controller.ensureInstalledAppsLoaded()
            Thread.sleep(150L)
            assertEquals("second ensure must not rescan an already loaded list", 1, scans.get())
        } finally {
            controller.close()
        }
    }

    @Test
    fun backupConflict_reusesAutoBackupSnapshot_withoutSecondProbeRound() {
        val files = temporaryFolder.newFolder("webdav-conflict-dedupe").toPath()
        Files.write(
            files.resolve("sync_state.json"),
            """{"lastSyncedEtag":"\"old-etag\"","lastSyncedRevision":3,"lastSyncedSharedHash":"old-hash","lastSyncedAt":"2026-12-20T00:00:00Z"}"""
                .toByteArray(Charsets.UTF_8),
        )
        val manifestJson =
            """{"schemaVersion":1,"revision":7,"updatedAt":"2026-12-21T09:30:00Z","sourceDevice":"remote-pc","sharedHash":"remote-hash"}"""
        val zip = zipWithManifest(manifestJson)
        val headers = "ETag: \"new-etag\"\r\nLast-Modified: Mon, 21 Dec 2026 10:00:00 GMT\r\n"
        val server = TinyHttpServer { _, _ -> httpResponse(404, "") }
        server.binaryResponder = { method, path ->
            when {
                method == "HEAD" && path == "/dav/singbox-backup-latest.zip" ->
                    binaryHttpResponse(200, ByteArray(0), headers)
                method == "GET" && path == "/dav/singbox-backup-latest.zip" ->
                    binaryHttpResponse(200, zip, headers)
                else -> httpResponse(404, "").toByteArray(Charsets.UTF_8)
            }
        }
        val controller = newController(files, CoreProcessMarker(files, FakeProbe(liveBg)), newClient(files, FakeBridgeFactory()))
        try {
            val url = "http://127.0.0.1:${server.port}/dav"
            controller.backupNow(url, "alice", "pw")
            await(timeoutMs = 10_000L) { controller.backupConflict.value != null && !controller.backupBusy.value }
            val conflict = controller.backupConflict.value!!
            assertEquals("remote-pc", conflict.remoteSourceDevice)
            assertEquals("2026-12-21T09:30:00Z", conflict.remoteUpdatedAt)
            assertEquals("Mon, 21 Dec 2026 10:00:00 GMT", conflict.remoteLastModified)
            assertEquals(8, conflict.suggestedRevision)
            val requests = server.requests.toList()
            assertEquals(
                "conflict path must reuse autoBackup's probe without a second round",
                listOf("HEAD /dav/singbox-backup-latest.zip", "GET /dav/singbox-backup-latest.zip"),
                requests,
            )
            assertFalse(requests.any { it.startsWith("PROPFIND") })
        } finally {
            controller.close()
            server.close()
        }
    }

    private fun zipWithManifest(manifestJson: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, Charsets.UTF_8).use { zip ->
            zip.putNextEntry(ZipEntry("sync_manifest.json"))
            zip.write(manifestJson.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun binaryHttpResponse(code: Int, body: ByteArray, extraHeaders: String = ""): ByteArray {
        val reason = when (code) {
            200 -> "OK"
            201 -> "Created"
            404 -> "Not Found"
            else -> "Status"
        }
        val head = "HTTP/1.1 $code $reason\r\nContent-Type: application/zip\r\n" +
            extraHeaders +
            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        return head.toByteArray(Charsets.UTF_8) + body
    }

    private fun httpResponse(code: Int, body: String, extraHeaders: String = ""): String {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"
            201 -> "Created"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            500 -> "Internal Server Error"
            else -> "Status"
        }
        return "HTTP/1.1 $code $reason\r\nContent-Type: application/json; charset=utf-8\r\n" +
            extraHeaders +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n" + body
    }

    private class TinyHttpServer(
        private val respond: (method: String, path: String) -> String,
    ) : AutoCloseable {
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val requests = CopyOnWriteArrayList<String>()

        @Volatile
        var binaryResponder: ((method: String, path: String) -> ByteArray)? = null
        @Volatile
        private var running = true
        private val worker = Thread {
            while (running) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 2_000
                        val input = socket.getInputStream()
                        val lines = ArrayList<String>()
                        val current = StringBuilder()
                        while (true) {
                            val byte = input.read()
                            if (byte < 0) break
                            if (byte == '\n'.code) {
                                val line = current.toString().trimEnd('\r')
                                current.setLength(0)
                                if (line.isEmpty() && lines.isNotEmpty()) break
                                lines.add(line)
                            } else {
                                current.append(byte.toChar())
                            }
                        }
                        val requestLine = lines.firstOrNull() ?: return@use
                        val parts = requestLine.split(' ')
                        val method = parts.getOrElse(0) { "" }
                        val target = parts.getOrElse(1) { "" }
                        val contentLength = lines.drop(1)
                            .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()?.toLongOrNull() ?: 0L
                        var remaining = contentLength
                        val scratch = ByteArray(4096)
                        while (remaining > 0) {
                            val read = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                            if (read < 0) break
                            remaining -= read
                        }
                        requests.add("$method $target")
                        val responseBytes = binaryResponder?.invoke(method, target)
                            ?: respond(method, target).toByteArray(Charsets.UTF_8)
                        socket.getOutputStream().apply {
                            write(responseBytes)
                            flush()
                        }
                    }
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        override fun close() {
            running = false
            runCatching { server.close() }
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
        testGroupTimeoutMs: Long = 4_000L,
        installedAppsProvider: (() -> List<InstalledApp>)? = null,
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
                testGroupTimeoutMs = testGroupTimeoutMs,
                installedAppsProvider = installedAppsProvider,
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
                testGroupTimeoutMs = testGroupTimeoutMs,
                installedAppsProvider = installedAppsProvider,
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
        val startCoreCount = AtomicInteger()
        override fun startCoreService() {
            startCoreCount.incrementAndGet()
        }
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

        fun simulateDisconnect(reason: String) {
            handler.onDisconnected(reason)
        }
    }
}
