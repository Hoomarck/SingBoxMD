package io.github.hoomarck.singboxmd.net

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ConnectivityBoundedReadTest {
    private fun response(body: ByteArray, contentLength: String? = null): Response =
        Response.Builder()
            .request(Request.Builder().url("https://example.invalid/geo").build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .apply { if (contentLength != null) header("Content-Length", contentLength) }
            .body(body.toResponseBody("text/plain".toMediaType()))
            .build()

    @Test
    fun readResponseTextBounded_acceptsBodyWithinLimit() {
        val text = "{\"ip\":\"203.0.113.1\"}"
        assertEquals(text, readResponseTextBounded(response(text.toByteArray()), 64))
    }

    @Test
    fun readResponseTextBounded_rejectsDeclaredContentLengthOverLimit() {
        val error = assertThrows(IOException::class.java) {
            readResponseTextBounded(response("small".toByteArray(), contentLength = "65"), 64)
        }
        assertTrue(error.message.orEmpty().contains("上限"))
    }

    @Test
    fun readResponseTextBounded_rejectsChunkedBodyOverLimitWhileStreaming() {
        val error = assertThrows(IOException::class.java) {
            readResponseTextBounded(response(ByteArray(128) { 'a'.code.toByte() }), 64)
        }
        assertTrue(error.message.orEmpty().contains("上限"))
        assertEquals(64 * 1024, ConnectivityCheckService.MAX_RESPONSE_BYTES)
    }
}
