package io.github.hoomarck.singboxmd.ui.screens

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionShareHelpersTest {
    @Test
    fun exportName_isPortableSafeAndKeepsUnicode() {
        assertEquals("My_Sub_.json", sanitizeSubscriptionExportName("  My/Sub?.  "))
        assertEquals("慈善_日常.json", sanitizeSubscriptionExportName("慈善:日常"))
        assertEquals("subscription.json", sanitizeSubscriptionExportName("  ...  "))
        assertEquals("a".repeat(80) + ".json", sanitizeSubscriptionExportName("a".repeat(120)))
    }

    @Test
    fun qrBudget_countsUtf8BytesNotCharacters() {
        assertTrue(fitsQrSharePayload("https://example.test/sub/" + "a".repeat(1190 - 29)))
        assertFalse(fitsQrSharePayload("a".repeat(MAX_QR_SHARE_BYTES + 1)))
        assertTrue(fitsQrSharePayload("中".repeat(400)))
        assertFalse(fitsQrSharePayload("中".repeat(401)))
    }

    @Test
    fun existingZxingCoreCanEncodeSharePayloadWithoutNewQrDependency() {
        val matrix = QRCodeWriter().encode("https://example.test/sub", BarcodeFormat.QR_CODE, 256, 256)
        assertTrue(matrix.width > 0 && matrix.height > 0)
    }
}
