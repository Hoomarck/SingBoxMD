package io.github.hoomarck.singboxmd.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.ui.theme.Spacing

/** Conservative UTF-8 byte budget for a reliably scannable displayed QR. */
internal const val MAX_QR_SHARE_BYTES: Int = 1200
private const val QR_BITMAP_SIZE: Int = 512
private val QrPaperEdgeShape = RoundedCornerShape(20.dp)
// The only literal colors are the QR paper/ink pixels required for scan contrast.
private val QrPaper = Color(0xFFFFFFFF)
private val QrInk = Color(0xFF000000)

internal data class QrSharePayload(
    val title: String,
    val content: String,
    val localConfig: Boolean,
)

internal fun fitsQrSharePayload(content: String): Boolean =
    content.toByteArray(Charsets.UTF_8).size <= MAX_QR_SHARE_BYTES

/** SAF display names are portable across Android providers and Windows exports. */
internal fun sanitizeSubscriptionExportName(rawName: String): String {
    val invalid = "\\/:*?\"<>|"
    val cleaned = buildString {
        for (char in rawName.trim()) {
            if (char.code < 0x20 || char in invalid) append('_') else append(char)
        }
    }.trim('.', ' ').take(80).ifBlank { "subscription" }
    return "$cleaned.json"
}

@SuppressLint("UseKtx")
private fun createQrBitmap(content: String): ImageBitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 2,
    )
    val matrix = QRCodeWriter().encode(
        content,
        BarcodeFormat.QR_CODE,
        QR_BITMAP_SIZE,
        QR_BITMAP_SIZE,
        hints,
    )
    val width = matrix.width
    val height = matrix.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val row = y * width
        for (x in 0 until width) {
            pixels[row + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
    }
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    bitmap.asImageBitmap()
}.getOrNull()

@Composable
internal fun SubscriptionQrDialog(payload: QrSharePayload, onDismiss: () -> Unit) {
    val qrImage = remember(payload.content) { createQrBitmap(payload.content) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
            shadowElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(Spacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(
                    text = stringResource(R.string.qr_share_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = payload.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Box(
                    modifier = Modifier
                        .size(264.dp)
                        .clip(QrPaperEdgeShape)
                        .background(QrPaper)
                        .padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (qrImage != null) {
                        Image(
                            bitmap = qrImage,
                            contentDescription = stringResource(R.string.qr_share_content_description, payload.title),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.None,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.qr_share_generate_failed),
                            color = QrInk,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Text(
                    text = stringResource(
                        if (payload.localConfig) R.string.qr_share_local_hint else R.string.qr_share_remote_hint,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    }
}
