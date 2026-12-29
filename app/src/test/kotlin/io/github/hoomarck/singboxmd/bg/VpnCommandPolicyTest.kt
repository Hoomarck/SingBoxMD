package io.github.hoomarck.singboxmd.bg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class VpnCommandPolicyTest {
    @Test
    fun normalStartThenStop_isCurrent_andUsesFullCleanupWithStartId() {
        var currentGeneration = 0L
        val startGen = ++currentGeneration
        assertTrue(VpnCommandPolicy.shouldRunStart(currentGeneration, startGen))
        val stopGen = ++currentGeneration
        val decision = VpnCommandPolicy.decideStop(currentGeneration, stopGen)
        assertTrue(decision.stopForeground)
        assertTrue(decision.stopService)
        val source = readServiceSource()
        assertTrue("normal cleanup must use startId-aware stopping", source.contains("stopSelfResult(startId)"))
        assertTrue(source.contains("notification.close(stopForeground = stopForeground)"))
    }

    @Test
    fun rapidStopThenStart_oldStopIsSuperseded_andKeepsForegroundNotificationAndService() {
        val stopGen = 2L
        val startGen = 3L
        val decision = VpnCommandPolicy.decideStop(startGen, stopGen)
        assertFalse("superseded STOP must not remove the foreground notification", decision.stopForeground)
        assertFalse("superseded STOP must not stopSelf", decision.stopService)
        assertTrue("the newer START must still run", VpnCommandPolicy.shouldRunStart(startGen, startGen))
    }

    @Test
    fun startThenStop_olderStartIsSkipped() {
        val startGen = 1L
        val stopGen = 2L
        assertFalse(
            "a queued START superseded by a newer STOP must be skipped",
            VpnCommandPolicy.shouldRunStart(stopGen, startGen),
        )
        assertFalse("older START must not remain current after STOP", VpnCommandPolicy.isCurrent(stopGen, startGen))
    }

    private fun readServiceSource(): String {
        var current: Path? = Paths.get("").toAbsolutePath().normalize()
        while (current != null) {
            val candidate = current.resolve("app/src/main/kotlin/io/github/hoomarck/singboxmd/bg/SingboxMdVpnService.kt")
            if (Files.isRegularFile(candidate)) return String(Files.readAllBytes(candidate), Charsets.UTF_8)
            current = current.parent
        }
        error("Cannot locate SingboxMdVpnService.kt")
    }
}
