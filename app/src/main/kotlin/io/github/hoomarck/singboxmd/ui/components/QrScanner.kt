package io.github.hoomarck.singboxmd.ui.components

import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * In-process CameraX preview with ZXing QR decoding on the Y luminance plane.
 * No Google Play Services or network scanner is involved.
 */
@Composable
fun QrScannerDialog(
    onDecoded: (String) -> Unit,
    onDismiss: () -> Unit,
    onFailure: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val previewView = remember {
            PreviewView(context).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
        }
        val active = remember { AtomicBoolean(true) }
        var error by remember { mutableStateOf(false) }

        DisposableEffect(lifecycleOwner) {
            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "singboxmd-qr-decode").apply { isDaemon = true }
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor, QrCodeAnalyzer { decoded ->
                if (!active.get()) return@QrCodeAnalyzer
                ContextCompat.getMainExecutor(context).execute {
                    if (active.compareAndSet(true, false)) {
                        onDecoded(decoded)
                    }
                }
            })
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener(
                {
                    try {
                        if (!active.get()) return@addListener
                        val provider = future.get()
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis,
                        )
                    } catch (_: Throwable) {
                        if (active.compareAndSet(true, false)) {
                            error = true
                            onFailure()
                        }
                    }
                },
                ContextCompat.getMainExecutor(context),
            )
            onDispose {
                active.set(false)
                if (future.isDone) runCatching { future.get().unbindAll() }
                analysis.clearAnalyzer()
                executor.shutdown()
            }
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize(),
                )
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(Spacing.md),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.action_close),
                            )
                        }
                        Text(
                            text = stringResource(R.string.qr_scanner_title),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f).padding(horizontal = Spacing.xs),
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(Spacing.lg),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shadowElevation = 6.dp,
                ) {
                    Text(
                        text = stringResource(
                            if (error) R.string.qr_scanner_unavailable else R.string.qr_scanner_hint,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(Spacing.md),
                    )
                }
            }
        }
    }
}

private fun newQrReader(): MultiFormatReader = MultiFormatReader().apply {
    setHints(
        mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8",
        ),
    )
}

/**
 * Decodes a QR code from a luminance (Y) plane of raw sensor bytes.
 *
 * ZXing's PlanarYUVLuminanceSource does not implement rotateCounterClockwise();
 * calling it throws UnsupportedOperationException. QR finder patterns make the
 * detector orientation-independent, so frames at 0/90/180/270 degrees decode
 * as-is. [yuv] must hold at least rowStride * height bytes; rowStride may be
 * larger than width when rows are padded. Returns null when no code is found.
 */
internal fun decodeQrFromYuv(
    yuv: ByteArray,
    rowStride: Int,
    width: Int,
    height: Int,
    reader: MultiFormatReader = newQrReader(),
): String? {
    if (width <= 0 || height <= 0 || rowStride < width) return null
    val required = rowStride.toLong() * height
    if (yuv.size.toLong() < required) return null
    return try {
        val source = PlanarYUVLuminanceSource(yuv, rowStride, height, 0, 0, width, height, false)
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: Throwable) {
        null
    } finally {
        reader.reset()
    }
}

private class QrCodeAnalyzer(
    private val onDecoded: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    private val delivered = AtomicBoolean(false)
    private var lastAttemptAt = 0L
    private val reader = newQrReader()

    override fun analyze(image: ImageProxy) {
        try {
            if (delivered.get()) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastAttemptAt < DECODE_INTERVAL_MS) return
            lastAttemptAt = now
            val decoded = decode(image) ?: return
            val text = decoded.trim()
            if (text.isNotEmpty() && delivered.compareAndSet(false, true)) {
                onDecoded(text)
            }
        } catch (_: Throwable) {
            // A frame that cannot be decoded is simply skipped; CameraX keeps streaming.
        } finally {
            reader.reset()
            image.close()
        }
    }

    private fun decode(image: ImageProxy): String? {
        if (image.planes.isEmpty()) return null
        val plane = image.planes[0]
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        val rowStride = plane.rowStride.coerceAtLeast(width)
        val required = rowStride.toLong() * height
        if (required <= 0L || required > Int.MAX_VALUE) return null
        val padded = ByteArray(required.toInt())
        val buffer = plane.buffer.duplicate()
        buffer.rewind()
        val length = min(buffer.remaining(), padded.size)
        if (length <= 0) return null
        buffer.get(padded, 0, length)
        return decodeQrFromYuv(padded, rowStride, width, height, reader)
    }

    private companion object {
        const val DECODE_INTERVAL_MS = 220L
    }
}
