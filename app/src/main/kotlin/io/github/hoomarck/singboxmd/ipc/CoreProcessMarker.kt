package io.github.hoomarck.singboxmd.ipc

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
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

/** Process entry reported by Android's ActivityManager for this app's own UID. */
data class AppProcessInfo(
    val pid: Int,
    val processName: String,
)

/** Returns this app's visible running processes, or null when unavailable. */
fun interface AppProcessLister {
    fun listOwnProcesses(): List<AppProcessInfo>?
}

private fun readProcfsBytes(path: String): ByteArray =
    Files.newInputStream(Paths.get(path)).use(InputStream::readBytes)

private fun readBootIdSafely(): String = runCatching {
    readProcfsBytes("/proc/sys/kernel/random/boot_id").toString(StandardCharsets.UTF_8).trim()
}.getOrDefault("")

/** Default Android/Linux procfs probe. Pure java.nio so unit tests can inject a fake. */
object ProcfsProcessProbe : ProcessProbe {
    override fun inspect(pid: Int): ProcessSnapshot? {
        if (pid <= 0) return null
        return try {
            // procfs pseudo-files report st_size == 0; never use Files.readAllBytes(Path).
            val stat = readProcfsBytes("/proc/$pid/stat").toString(StandardCharsets.UTF_8)
            val close = stat.lastIndexOf(')')
            if (close < 0) return null
            // After "(comm)", token[0] is field 3 (state), so field 22
            // (starttime) is token index 19. This changes on PID reuse.
            val tokens = stat.substring(close + 1).trim().split(Regex("""[\s\p{Z}]+"""))
            val startTicks = tokens.getOrNull(19)?.takeIf { it.isNotEmpty() } ?: return null
            val commandLine = runCatching {
                readProcfsBytes("/proc/$pid/cmdline").toString(StandardCharsets.UTF_8)
                    .replace('\u0000', ' ')
                    .trim()
            }.getOrDefault("")
            ProcessSnapshot(commandLine, startTicks, readBootIdSafely())
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Tiny cross-process liveness hint written by :bg after sing-box started and
 * cleared on cleanup. It carries PID + process start ticks + boot id. On Android
 * ActivityManager.getRunningAppProcesses() (own UID only) is authoritative for
 * :bg existence when available, and procfs startTicks/bootId guard PID reuse
 * whenever procfs is readable. Falls back to pure procfs when ActivityManager
 * is unavailable (e.g. local JVM unit tests).
 */
class CoreProcessMarker(
    filesDir: Path,
    private val probe: ProcessProbe = ProcfsProcessProbe,
    private val expectedProcessSuffix: String = ":bg",
    private val appProcessLister: AppProcessLister? = null,
    private val logWarning: (String, Throwable?) -> Unit = { _, _ -> },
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
            if (pid <= 0) return false

            val processes = listOwnProcessesSafely()
            if (!processes.isNullOrEmpty()) {
                val bgAlive = processes.any { it.pid == pid && it.processName.endsWith(expectedProcessSuffix) }
                if (!bgAlive) return false
                // ActivityManager confirms this :bg process is alive. Use procfs
                // only to reject PID reuse / reboot when procfs is readable.
                val snapshot = runCatching { probe.inspect(pid) }.getOrNull() ?: return true
                if (parts[2].isNotEmpty() && snapshot.startTicks.isNotEmpty() && parts[2] != snapshot.startTicks) {
                    return false
                }
                if (parts[3].isNotEmpty() && snapshot.bootId.isNotEmpty() && parts[3] != snapshot.bootId) {
                    return false
                }
                return true
            }

            // ActivityManager unavailable (null/empty): fall back to pure procfs.
            if (parts[2].isEmpty() || parts[3].isEmpty()) return false
            val snapshot = probe.inspect(pid) ?: return false
            snapshot.startTicks == parts[2] &&
                snapshot.bootId == parts[3] &&
                snapshot.commandLine.endsWith(expectedProcessSuffix)
        } catch (_: Exception) {
            false
        }
    }

    private fun listOwnProcessesSafely(): List<AppProcessInfo>? =
        runCatching { appProcessLister?.listOwnProcesses() }.getOrNull()

    /**
     * Marker file was explicitly removed (normal STOP or onRevoke cleanup), as
     * opposed to a transient read hiccup on an existing marker file.
     */
    fun isExplicitlyCleared(): Boolean =
        runCatching { !Files.isRegularFile(file) }.getOrDefault(false)

    /**
     * Must be called from the :bg worker thread with that process's PID.
     * Writes a degraded marker instead of dropping it when procfs fields fail.
     */
    fun markRunning(pid: Int): Boolean {
        if (pid <= 0) return false
        return try {
            val snapshot = runCatching { probe.inspect(pid) }.getOrNull()
            if (snapshot != null && snapshot.commandLine.isNotEmpty() &&
                !snapshot.commandLine.endsWith(expectedProcessSuffix)
            ) {
                logWarning("Refusing to write marker for non-bg process pid=$pid (${snapshot.commandLine})", null)
                return false
            }
            val startTicks = snapshot?.startTicks.orEmpty()
            val bootId = snapshot?.bootId.orEmpty().ifEmpty { readBootIdSafely() }
            if (snapshot == null || startTicks.isEmpty()) {
                logWarning("procfs startTicks unavailable for pid=$pid; writing degraded marker", null)
            }
            val payload = "$MARKER_RUNNING|$pid|$startTicks|$bootId"
            writeAtomically(file, tempFile, payload)
            true
        } catch (error: Exception) {
            logWarning("Unable to write core process marker for pid=$pid", error)
            false
        }
    }

    private fun writeAtomically(target: Path, temp: Path, payload: String) {
        Files.createDirectories(target.parent)
        Files.write(temp, payload.toByteArray(StandardCharsets.UTF_8))
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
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

        /**
         * Production factory backed by ActivityManager for this app's own
         * processes (main + :bg share the same UID, no extra permission needed)
         * plus a procfs probe for PID-reuse verification.
         */
        fun forContext(context: Context): CoreProcessMarker {
            val appContext = context.applicationContext
            val pkg = appContext.packageName
            return CoreProcessMarker(
                filesDir = appContext.filesDir.toPath(),
                probe = ProcfsProcessProbe,
                expectedProcessSuffix = ":bg",
                appProcessLister = AppProcessLister {
                    val am = appContext.getSystemService(ActivityManager::class.java)
                        ?: return@AppProcessLister null
                    am.runningAppProcesses?.mapNotNull { info ->
                        val name = info.processName
                        if (name == pkg || name.startsWith("$pkg:")) {
                            AppProcessInfo(info.pid, name)
                        } else {
                            null
                        }
                    }
                },
                logWarning = { message, error ->
                    runCatching { Log.w("CoreProcessMarker", message, error) }
                    Unit
                },
            )
        }
    }
}
