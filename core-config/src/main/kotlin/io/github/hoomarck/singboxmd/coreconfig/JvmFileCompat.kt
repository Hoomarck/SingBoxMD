package io.github.hoomarck.singboxmd.coreconfig

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Android API 29 (Java 8) compatible file helpers for the pure-JVM modules.
 *
 * These modules are compiled against a desktop JDK 17 toolchain and therefore
 * bypass Android Lint's NewApi checks. Never call Java 9+ convenience methods
 * from runtime code; route text and byte reads/writes through these wrappers.
 */
object JvmFileCompat {
    @JvmStatic
    fun readBytes(path: Path): ByteArray = Files.readAllBytes(path)

    @JvmStatic
    fun readText(path: Path, charset: Charset = StandardCharsets.UTF_8): String =
        String(readBytes(path), charset)

    @JvmStatic
    fun writeBytes(path: Path, bytes: ByteArray) {
        Files.write(path, bytes)
    }

    @JvmStatic
    fun writeText(path: Path, text: String, charset: Charset = StandardCharsets.UTF_8) {
        writeBytes(path, text.toByteArray(charset))
    }
}
