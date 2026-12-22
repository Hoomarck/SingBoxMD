package io.github.hoomarck.singboxmd.coreconfig

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.Path

internal fun readUtf8(path: Path, charset: Charset = StandardCharsets.UTF_8): String =
    JvmFileCompat.readText(path, charset)

internal fun writeUtf8(path: Path, text: String, charset: Charset = StandardCharsets.UTF_8) {
    JvmFileCompat.writeText(path, text, charset)
}
