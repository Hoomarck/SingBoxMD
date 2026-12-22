package io.github.hoomarck.singboxmd.coresync

import okhttp3.Headers
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.LinkedHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal fun headersOfPairs(vararg pairs: Pair<String, String>): Headers {
    val builder = Headers.Builder()
    for ((name, value) in pairs) builder.add(name, value)
    return builder.build()
}

internal fun writeFile(root: Path, relative: String, bytes: ByteArray): Path {
    val target = root.resolve(relative)
    target.parent?.let { Files.createDirectories(it) }
    Files.write(target, bytes)
    return target
}

internal fun writeFile(root: Path, relative: String, text: String): Path =
    writeFile(root, relative, text.toByteArray(Charsets.UTF_8))

internal fun readUtf8(path: Path, charset: Charset = Charsets.UTF_8): String =
    FileSupport.readText(path, charset)

internal fun writeUtf8(path: Path, text: String, charset: Charset = Charsets.UTF_8) {
    Files.write(path, text.toByteArray(charset))
}

internal fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
    val buffer = ByteArrayOutputStream()
    ZipOutputStream(buffer, Charsets.UTF_8).use { zip ->
        for ((name, bytes) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
    return buffer.toByteArray()
}

internal fun buildTextZip(vararg entries: Pair<String, String>): ByteArray =
    buildZip(entries.map { (name, text) -> name to text.toByteArray(Charsets.UTF_8) })

internal fun readZipEntries(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
    val result = LinkedHashMap<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes), Charsets.UTF_8).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            result[entry.name] = zip.readBytes()
            zip.closeEntry()
        }
    }
    return result
}

internal fun sampleSrs(marker: Int): ByteArray =
    byteArrayOf('S'.code.toByte(), 'R'.code.toByte(), 'S'.code.toByte()) + ByteArray(20) { marker.toByte() }

internal const val VALID_SOURCE_RULES: String = """{"version":2,"rules":[{"domain_suffix":["example.invalid"]}]}"""
