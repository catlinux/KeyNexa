package io.github.catlinux.keynexa.app.ui.edit

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import io.github.catlinux.keynexa.app.R
import io.github.catlinux.keynexa.qr.QrDecoder
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private val ScannerPadding = 20.dp
private val ScannerGap = 12.dp
private const val ANALYSIS_WIDTH = 1280
private const val ANALYSIS_HEIGHT = 960
private val AnalysisSize = Size(ANALYSIS_WIDTH, ANALYSIS_HEIGHT)
private const val REJECT_PAUSE_MILLIS = 1_500L

/**
 * A full-screen camera that reads QR codes and hands the text of each one to [onCode] on the main thread. [onCode]
 * answers true when it took the code, and the scanner then stops reading; a false (not what was wanted) shows
 * [problem] and pauses for a moment before reading again.
 *
 * Frames are analysed in memory on a background thread and never stored: the brightness plane is copied, decoded and
 * zeroed, and the frame is released at once. The caller must hold the `CAMERA` permission before showing this.
 */
@Composable
internal fun QrScannerDialog(
    problem: String?,
    onCode: (String) -> Boolean,
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(ScannerPadding),
                verticalArrangement = Arrangement.spacedBy(ScannerGap),
            ) {
                Text(
                    text = stringResource(R.string.edit_totp_scan_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    CameraPreview(onCode = onCode)
                }
                Text(
                    text = problem ?: stringResource(R.string.edit_totp_scan_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color =
                        if (problem == null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                )
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                    Text(text = stringResource(R.string.edit_totp_scan_close))
                }
            }
        }
    }
}

@Composable
private fun CameraPreview(onCode: (String) -> Boolean) {
    val context = LocalContext.current
    val owner = remember(context) { context.lifecycleOwner() }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val taken = remember { AtomicBoolean(false) }
    val currentOnCode by rememberUpdatedState(onCode)
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            taken.set(true)
            provider?.unbindAll()
            executor.shutdown()
        }
    }
    if (owner == null) return
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { viewContext ->
            val view =
                PreviewView(viewContext).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    // A TextureView draws inside the window, so FLAG_SECURE also hides the code in the preview; the
                    // default SurfaceView is a separate layer that older Android versions do not always cover.
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                }
            val mainExecutor = ContextCompat.getMainExecutor(viewContext)
            val future = ProcessCameraProvider.getInstance(viewContext)
            future.addListener(
                {
                    val cameraProvider = cameraProviderOf(future) ?: return@addListener
                    provider = cameraProvider
                    val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    val analysis = analysisUseCase()
                    val pausedUntil = AtomicLong(0)
                    analysis.setAnalyzer(executor) { image ->
                        val idle = taken.get() || SystemClock.elapsedRealtime() < pausedUntil.get()
                        val luminance = if (idle) null else image.luminance()
                        val width = image.width
                        val height = image.height
                        image.close()
                        if (luminance == null) return@setAnalyzer
                        val text = QrDecoder.decodeLuminance(luminance, width, height)
                        luminance.fill(0)
                        if (text != null && taken.compareAndSet(false, true)) {
                            mainExecutor.execute {
                                if (!currentOnCode(text)) {
                                    pausedUntil.set(SystemClock.elapsedRealtime() + REJECT_PAUSE_MILLIS)
                                    taken.set(false)
                                }
                            }
                        }
                    }
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                },
                mainExecutor,
            )
            view
        },
    )
}

/** Analysis frames big enough for a dense code, and only the newest one while the decoder is busy. */
private fun analysisUseCase(): ImageAnalysis =
    ImageAnalysis
        .Builder()
        .setResolutionSelector(
            ResolutionSelector
                .Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(AnalysisSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                ).build(),
        ).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()

@Suppress("SwallowedException")
private fun cameraProviderOf(future: com.google.common.util.concurrent.ListenableFuture<ProcessCameraProvider>) =
    try {
        future.get()
    } catch (failure: ExecutionException) {
        null
    } catch (failure: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    }

/** The brightness plane of a camera frame with its row padding removed, or null for a layout this does not read. */
private fun ImageProxy.luminance(): ByteArray? {
    val plane = planes.firstOrNull() ?: return null
    if (plane.pixelStride != 1) return null
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val packed = ByteArray(width * height)
    for (row in 0 until height) {
        buffer.position(row * rowStride)
        buffer.get(packed, row * width, width)
    }
    return packed
}

private tailrec fun Context.lifecycleOwner(): LifecycleOwner? =
    when (this) {
        is LifecycleOwner -> this
        is ContextWrapper -> baseContext.lifecycleOwner()
        else -> null
    }
