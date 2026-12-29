package io.github.hoomarck.singboxmd.ui.components

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrScannerDecodeTest {
    private val payload = "sing-box://import?name=本地配置&id=qr-test-2026"

    @Test
    fun decodeQrFromYuv_decodesAllFourOrientations_withoutRowPadding() {
        val pixels = encode(payload)
        for (rotation in listOf(0, 90, 180, 270)) {
            val rotated = rotate(pixels, rotation)
            assertEquals(
                "rotation=$rotation",
                payload,
                decodeQrFromYuv(rotated, SIZE, SIZE, SIZE),
            )
        }
    }

    @Test
    fun decodeQrFromYuv_decodesAllFourOrientations_withPaddedRowStride() {
        val pixels = encode(payload)
        val padding = 37
        for (rotation in listOf(0, 90, 180, 270)) {
            val rotated = rotate(pixels, rotation)
            val rowStride = SIZE + padding
            // Extra trailing bytes below the last row mimic CameraX buffers whose
            // storage is padded beyond the visible width/height.
            val padded = ByteArray(rowStride * (SIZE + 5)) { 0x7F }
            for (y in 0 until SIZE) {
                System.arraycopy(rotated, y * SIZE, padded, y * rowStride, SIZE)
            }
            assertEquals(
                "rotation=$rotation, rowStride=$rowStride",
                payload,
                decodeQrFromYuv(padded, rowStride, SIZE, SIZE),
            )
        }
    }

    @Test
    fun decodeQrFromYuv_returnsNullForInvalidGeometryAndBlankFrames() {
        val blank = ByteArray(SIZE * SIZE) { 0xFF.toByte() }
        assertNull(decodeQrFromYuv(blank, SIZE, SIZE, SIZE))
        assertNull(decodeQrFromYuv(blank, SIZE, 0, SIZE))
        assertNull(decodeQrFromYuv(blank, SIZE, SIZE, 0))
        assertNull("rowStride smaller than width must not throw", decodeQrFromYuv(blank, SIZE - 1, SIZE, SIZE))
        assertNull("short buffer must not throw", decodeQrFromYuv(ByteArray(10), SIZE, SIZE, SIZE))
        assertNull(decodeQrFromYuv(blank, SIZE, SIZE, SIZE, MultiFormatReader()))
    }

    private fun encode(text: String): ByteArray {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 4,
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, SIZE, SIZE, hints)
        assertTrue(matrix.width == SIZE && matrix.height == SIZE)
        return ByteArray(SIZE * SIZE) { index ->
            val x = index % SIZE
            val y = index / SIZE
            if (matrix[x, y]) 0.toByte() else 0xFF.toByte()
        }
    }

    private fun rotate(source: ByteArray, degrees: Int): ByteArray {
        if (degrees == 0) return source.copyOf()
        val out = ByteArray(SIZE * SIZE)
        for (y in 0 until SIZE) {
            for (x in 0 until SIZE) {
                val value = source[y * SIZE + x]
                when (degrees) {
                    90 -> out[x * SIZE + (SIZE - 1 - y)] = value
                    180 -> out[(SIZE - 1 - y) * SIZE + (SIZE - 1 - x)] = value
                    270 -> out[(SIZE - 1 - x) * SIZE + y] = value
                    else -> error("unsupported rotation $degrees")
                }
            }
        }
        return out
    }

    private companion object {
        const val SIZE = 400
    }
}
