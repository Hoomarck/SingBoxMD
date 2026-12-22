package io.github.hoomarck.singboxmd.ipc

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Identity fields of a live OS process, read from procfs. */
data class ProcessSnapshot(
    val commandLine: String,
    val startTicks: String,
    val bootId: String,
)

fun interface ProcessProbe {
    fun inspect(pid: Int): ProcessSnapshot?
}

/** Default Android/Linux procfs probe. Pure java.nio so unit tests can inject a fake. */
object ProcfsProcessProbe : ProcessProbe {
    override fun inspect(pid: Int): ProcessSnapshot? {
        if (pid <= 0) return null
        return try {
            val stat = Files.readAllBytes(java.nio.file.Paths.get("/proc/$pid/stat"))
                .toString(StandardCharsets.UTF_8)
            val close = stat.lastIndexOf(')')
            if (close < 0) return null
            // After "(comm)", token[0] is field 3 (state), so field 22
            // (starttime) is token index 19. This changes on PID reuse.
            val tokens = stat.substring(close + 1).trim().split(Regex("""[\s\p{Z}]+"""))
            val startTicks = tokens.getOrNull(19) ?: return null
            val commandLine = Files.readAllBytes(java.nio.file.Paths.get("/proc/$pid/cmdline"))
                .toString(StandardCharsets.UTF_8)
                .replace('\u0000', ' ')
                .trim()
            val bootId = runCatching {
                Files.readAllBytes(java.nio.file.Paths.get("/proc/sys/kernel/random/boot_id"))
                    .toString(StandardCharsets.UTF_8)
                    .trim()
            }.getOrDefault("")
            ProcessSnapshot(commandLine, startTicks, bootId)
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Tiny cross-process liveness hint written by :bg after sing-box started and
 * cleared on cleanup. It carries PID + process start ticks + boot id, and is
 * only trusted while a live process with the expected :bg command line still
 * has the same identity. A crash, Force Stop, reboot or PID reuse therefore
 * expires the hint instead of creating a permanent ghost VPN connection.
 */
class CoreProcessMarker(
    filesDir: Path,
    private val probe: ProcessProbe = ProcfsProcessProbe,
    private val expectedProcessSuffix: String = ":bg",
) {
    val file: Path = filesDir.toAbsolutePath().normalize().resolve(FILE_NAME)
    private val tempFile: Path = file.resolveSibling(".$FILE_NAME.tmp")
    val failureFile: Path = filesDir.toAbsolutePath().normalize().resolve(FAILURE_FILE_NAME)
    private val failureTempFile: Path = failureFile.resolveSibling(".$FAILURE_FILE_NAME.tmp")

    fun isRunning(): Boolean {
        return try {
            if (!Files.isRegularFile(file)) return false
            val parts = Files.readAllBytes(file).toString(StandardCharsets.UTF_8).trim().split('|')
            if (parts.size != 4 || parts[0] != MARKER_RUNNING) return false
            val pid = parts[1].toIntOrNull() ?: return false
            val snapshot = probe.inspect(pid) ?: return false
            snapshot.startTicks == parts[2] &&
                snapshot.bootId == parts[3] &&
                snapshot.commandLine.endsWith(expectedProcessSuffix)
        } catch (_: Exception) {
            false
        }
    }

    /** Must be called from the :bg worker thread with that process's PID. */
    fun markRunning(pid: Int) {
        try {
            val snapshot = probe.inspect(pid) ?: return
            if (!snapshot.commandLine.endsWith(expectedProcessSuffix)) return
            Files.createDirectories(file.parent)
            val payload = "$MARKER_RUNNING|$pid|${snapshot.startTicks}|${snapshot.bootId}"
            Files.write(tempFile, payload.toByteArray(StandardCharsets.UTF_8))
            try {
                Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: Exception) {
            // Status marker loss must never break VPN startup.
        }
    }

    fun clear() {
        try {
            Files.deleteIfExists(file)
            Files.deleteIfExists(tempFile)
        } catch (_: Exception) {
            // Best effort cleanup.
        }
    }

    /**
     * Persists the last :bg startup failure for the main process. The error is
     * separate from the liveness marker so cleanup cannot erase the reason.
     */
    fun recordFailure(message: String) {
        try {
            val detail = message.trim().ifEmpty { "Unknown core startup failure" }.take(MAX_FAILURE_LENGTH)
            Files.createDirectories(failureFile.parent)
            Files.write(failureTempFile, detail.toByteArray(StandardCharsets.UTF_8))
            try {
                Files.move(
                    failureTempFile,
                    failureFile,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(failureTempFile, failureFile, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: Exception) {
            // Error reporting is best effort; the thrown exception still aborts :bg startup.
        }
    }

    fun readFailure(): String? {
        return try {
            if (!Files.isRegularFile(failureFile)) return null
            Files.readAllBytes(failureFile).toString(StandardCharsets.UTF_8)
                .trim()
                .takeIf { it.isNotEmpty() }
                ?.take(MAX_FAILURE_LENGTH)
        } catch (_: Exception) {
            null
        }
    }

    fun clearFailure() {
        try {
            Files.deleteIfExists(failureFile)
            Files.deleteIfExists(failureTempFile)
        } catch (_: Exception) {
            // Best effort cleanup.
        }
    }

    companion object {
        const val FILE_NAME: String = ".core_running"
        const val FAILURE_FILE_NAME: String = ".core_error"
        private const val MARKER_RUNNING: String = "running"
        private const val MAX_FAILURE_LENGTH: Int = 512
    }
}
