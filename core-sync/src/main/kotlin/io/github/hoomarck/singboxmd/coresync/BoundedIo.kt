package io.github.hoomarck.singboxmd.coresync

import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Raised as soon as a bounded stream would exceed its byte budget. */
internal class BoundedReadException(message: String) : IOException(message)

/** Pure Java 8 stream helpers that abort as soon as a byte budget is exceeded. */
internal object BoundedIo {
    fun read(input: InputStream, limit: Int, label: String): ByteArray {
        val out = ByteArrayOutputStream(minOf(limit, 8192).coerceAtLeast(0))
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit.toLong()) throw BoundedReadException("$label 超过 $limit 字节上限")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    fun readResponse(response: Response, limit: Int, label: String): ByteArray {
        val declared = response.header("Content-Length")?.trim()?.toLongOrNull()
        if (declared != null && declared > limit.toLong()) {
            throw BoundedReadException("$label 响应超过 $limit 字节上限")
        }
        val body = response.body ?: throw IOException("$label 响应为空")
        return body.use { read(it.byteStream(), limit, label) }
    }
}
