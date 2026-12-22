package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.PrettyJson
import io.github.hoomarck.singboxmd.coreconfig.JvmFileCompat
import kotlinx.serialization.json.JsonElement
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID

/** Filesystem primitives shared by profiles, rule sets and backups. */
internal object FileSupport {
    val UTF8: java.nio.charset.Charset = StandardCharsets.UTF_8

    /** Java 8 / Android API 29 compatible read helpers. */
    fun readBytes(path: Path): ByteArray = JvmFileCompat.readBytes(path)

    fun readText(path: Path, charset: java.nio.charset.Charset = UTF8): String =
        JvmFileCompat.readText(path, charset)

    fun pretty(element: JsonElement): String =
        PrettyJson.encodeToString(JsonElement.serializer(), element)

    /**
     * Writes to a sibling temporary file with UTF-8 (no BOM), flushes/closes it,
     * then atomically replaces the destination where the filesystem supports it.
     */
    fun writeAtomically(target: Path, bytes: ByteArray) {
        val absolute = target.toAbsolutePath().normalize()
        val parent = absolute.parent ?: throw IllegalArgumentException("Target has no parent: $target")
        Files.createDirectories(parent)
        val temp = parent.resolve(".${absolute.fileName}.${UUID.randomUUID()}.tmp")
        try {
            Files.write(
                temp,
                bytes,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
            )
            moveReplacing(temp, absolute)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun writeTextAtomically(target: Path, text: String) = writeAtomically(target, text.toByteArray(UTF8))

    fun moveReplacing(source: Path, target: Path) {
        target.parent?.let { Files.createDirectories(it) }
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun deleteEmptyDirectory(directory: Path) {
        try {
            if (Files.isDirectory(directory)) {
                val empty = Files.newDirectoryStream(directory).use { !it.iterator().hasNext() }
                if (empty) Files.deleteIfExists(directory)
            }
        } catch (_: Exception) {
            // An empty directory is harmless; cleanup is best effort.
        }
    }
}
