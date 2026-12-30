package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.ipc.AppProcessInfo
import io.github.hoomarck.singboxmd.ipc.AppProcessLister
import io.github.hoomarck.singboxmd.ipc.CoreProcessMarker
import io.github.hoomarck.singboxmd.ipc.ProcessProbe
import io.github.hoomarck.singboxmd.ipc.ProcessSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class CoreProcessMarkerTest {
    @get:Rule
    val temporaryFolder: TemporaryFolder = TemporaryFolder()

    private val live = ProcessSnapshot(
        commandLine = "io.github.hoomarck.singboxmd:bg",
        startTicks = "123456",
        bootId = "boot-1",
    )

    private class FakeProbe(var snapshot: ProcessSnapshot?) : ProcessProbe {
        override fun inspect(pid: Int): ProcessSnapshot? = snapshot
    }

    private class MutableLister(var value: List<AppProcessInfo>?) : AppProcessLister {
        override fun listOwnProcesses(): List<AppProcessInfo>? = value
    }

    @Test
    fun marker_isValidOnlyForTheSameLiveBgProcessIdentity() {
        val files = temporaryFolder.newFolder("marker").toPath()
        val probe = FakeProbe(live)
        val marker = CoreProcessMarker(files, probe)
        assertFalse(marker.isRunning())

        marker.markRunning(4321)
        assertTrue(marker.isRunning())
        assertTrue(Files.isRegularFile(marker.file))
        assertTrue(Files.readAllBytes(marker.file).toString(Charsets.UTF_8).contains("|4321|"))

        probe.snapshot = null // process dead / Force Stop
        assertFalse(marker.isRunning())
        probe.snapshot = live.copy(startTicks = "123457") // PID reused by a new process
        assertFalse(marker.isRunning())
        probe.snapshot = live.copy(bootId = "boot-2") // stale marker after reboot
        assertFalse(marker.isRunning())
        probe.snapshot = live.copy(commandLine = "com.example.other") // not :bg
        assertFalse(marker.isRunning())

        probe.snapshot = live
        marker.clear()
        assertFalse(marker.isRunning())
        assertFalse(Files.exists(marker.file))
    }

    @Test
    fun staleOrWrongProcessMarker_isNeverWrittenOrTrusted() {
        val files = temporaryFolder.newFolder("stale-marker").toPath()
        val probe = FakeProbe(live.copy(commandLine = "com.example.other"))
        val marker = CoreProcessMarker(files, probe)
        marker.markRunning(99)
        assertFalse(Files.exists(marker.file))

        Files.write(marker.file, "stopped".toByteArray())
        probe.snapshot = live
        assertFalse(marker.isRunning())
    }

    @Test
    fun activityManagerProbe_acceptsLiveBgProcessWhenProcIsUnreadable() {
        val files = temporaryFolder.newFolder("am-alive-no-proc").toPath()
        // :bg itself can read /proc/self at startup; the main process later
        // cannot read cross-process /proc due to hidepid/SELinux.
        val bgProbe = FakeProbe(live)
        val markerWrittenByBg = CoreProcessMarker(files, bgProbe)
        assertTrue(markerWrittenByBg.markRunning(21205))

        val lister = MutableLister(
            listOf(
                AppProcessInfo(13099, "io.github.hoomarck.singboxmd"),
                AppProcessInfo(21205, "io.github.hoomarck.singboxmd:bg"),
            ),
        )
        val mainProcessMarker = CoreProcessMarker(
            filesDir = files,
            probe = FakeProbe(null), // cross-process /proc denied
            appProcessLister = lister,
        )
        assertTrue("ActivityManager must prove :bg is alive even when /proc is unreadable", mainProcessMarker.isRunning())

        // Partial degraded marker (no startTicks) is still accepted when AM confirms PID.
        Files.write(mainProcessMarker.file, "running|21205||boot-1".toByteArray())
        assertTrue("degraded marker without startTicks must be trusted with AM liveness", mainProcessMarker.isRunning())
    }

    @Test
    fun activityManagerProbe_rejectsDeadOrNonBgPidEvenIfProcStillLooksAlive() {
        val files = temporaryFolder.newFolder("am-dead").toPath()
        CoreProcessMarker(files, FakeProbe(live)).markRunning(21205)
        // PID reused by a non-bg process or another app's entry; /proc still returns data.
        val lister = MutableLister(listOf(AppProcessInfo(13099, "io.github.hoomarck.singboxmd")))
        val marker = CoreProcessMarker(files, FakeProbe(live), appProcessLister = lister)
        assertFalse(marker.isRunning())

        // Main process entry exists in AM, but recorded PID is now owned by main process, not :bg.
        lister.value = listOf(AppProcessInfo(21205, "io.github.hoomarck.singboxmd"))
        assertFalse(marker.isRunning())

        // PID not in non-empty list -> definitely exited.
        lister.value = listOf(
            AppProcessInfo(13099, "io.github.hoomarck.singboxmd"),
            AppProcessInfo(99999, "io.github.hoomarck.singboxmd:bg"),
        )
        assertFalse(marker.isRunning())
    }

    @Test
    fun activityManagerProbe_enforcesPidReuseStartTicksAndBootIdWhenProcIsReadable() {
        val files = temporaryFolder.newFolder("am-pid-reuse").toPath()
        CoreProcessMarker(files, FakeProbe(live)).markRunning(21205)
        val lister = MutableLister(listOf(AppProcessInfo(21205, "io.github.hoomarck.singboxmd:bg")))
        val probe = FakeProbe(live)
        val marker = CoreProcessMarker(files, probe, appProcessLister = lister)
        assertTrue(marker.isRunning())

        probe.snapshot = live.copy(startTicks = "999999")
        assertFalse("startTicks mismatch must reject PID reuse even when AM has same pid", marker.isRunning())
        probe.snapshot = live.copy(bootId = "boot-after-reboot")
        assertFalse("bootId mismatch must reject stale marker after reboot", marker.isRunning())
        probe.snapshot = live
        assertTrue(marker.isRunning())
    }

    @Test
    fun activityManagerUnavailable_fallsBackToProcfsProbe() {
        val files = temporaryFolder.newFolder("am-fallback").toPath()
        CoreProcessMarker(files, FakeProbe(live)).markRunning(21205)
        val probe = FakeProbe(live)
        val nullLister = CoreProcessMarker(files, probe, appProcessLister = MutableLister(null))
        assertTrue(nullLister.isRunning())
        val emptyLister = CoreProcessMarker(files, probe, appProcessLister = MutableLister(emptyList()))
        assertTrue(emptyLister.isRunning())
        val throwingLister = CoreProcessMarker(files, probe, appProcessLister = AppProcessLister { error("service unavailable") })
        assertTrue(throwingLister.isRunning())

        probe.snapshot = null
        assertFalse("when AM unavailable and procfs says dead, must be false", nullLister.isRunning())
    }

    @Test
    fun markRunning_degradesGracefullyWhenProcFieldsMissing_orWritesWhenProcThrows() {
        val files = temporaryFolder.newFolder("degraded-write").toPath()
        val warnings = ArrayList<String>()
        val degradedProbe = FakeProbe(ProcessSnapshot(commandLine = "io.github.hoomarck.singboxmd:bg", startTicks = "", bootId = ""))
        val marker = CoreProcessMarker(files, degradedProbe, logWarning = { m, _ -> warnings.add(m) })
        assertTrue("missing startTicks must not abort markRunning", marker.markRunning(4321))
        assertTrue(Files.isRegularFile(marker.file))
        assertTrue(Files.readAllBytes(marker.file).toString(Charsets.UTF_8).startsWith("running|4321||"))
        assertTrue(warnings.isNotEmpty())

        // Readable by ActivityManager later even though startTicks was missing.
        val amReader = CoreProcessMarker(
            filesDir = files,
            probe = FakeProbe(null),
            appProcessLister = MutableLister(listOf(AppProcessInfo(4321, "io.github.hoomarck.singboxmd:bg"))),
        )
        assertTrue(amReader.isRunning())

        // Pure procfs fallback (no AM) refuses a degraded marker with missing startTicks.
        assertFalse("pure procfs path must still require exact startTicks match", marker.isRunning())
    }

    @Test
    fun failureMarker_survivesRunningMarkerCleanup_andCanBeConsumedByMainProcess() {
        val files = temporaryFolder.newFolder("failure-marker").toPath()
        val marker = CoreProcessMarker(files, FakeProbe(live))
        assertNull(marker.readFailure())

        marker.recordFailure("VpnService.Builder.establish() returned null")
        assertEquals("VpnService.Builder.establish() returned null", marker.readFailure())
        assertTrue(Files.isRegularFile(marker.failureFile))

        marker.clear()
        assertEquals(
            "clearing the liveness marker must not hide the startup failure",
            "VpnService.Builder.establish() returned null",
            marker.readFailure(),
        )

        marker.clearFailure()
        assertNull(marker.readFailure())
        assertFalse(Files.exists(marker.failureFile))
    }
}
