package io.github.hoomarck.singboxmd.ui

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
