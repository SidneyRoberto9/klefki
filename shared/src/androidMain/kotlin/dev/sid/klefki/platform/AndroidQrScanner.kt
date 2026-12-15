package dev.sid.klefki.platform

import android.os.SystemClock
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

/**
 * Suppresses a text seen again within [windowMs]. The window slides on every sighting, so a QR that stays
 * in view is reported once, and aiming at it again after looking away (or dismissing a result) scans it again.
 */
internal class ScanDeduper(private val windowMs: Long = 2_000, private val now: () -> Long) {
    private var last: String? = null
    private var lastAt = 0L

    fun accept(text: String): Boolean {
        val t = now()
        val repeat = text == last && t - lastAt < windowMs
        last = text
        lastAt = t
        return !repeat
    }
}

/** Camera preview bound to the activity lifecycle; ML Kit (bundled model) decodes QR codes only. */
class AndroidQrScanner(private val activity: FragmentActivity) : QrScannerView {
    @Composable
    override fun Content(modifier: Modifier, torch: Boolean, onScan: (String) -> Unit) {
        val currentOnScan by rememberUpdatedState(onScan)
        var camera by remember { mutableStateOf<Camera?>(null) }
        val previewView = remember { PreviewView(activity).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }

        DisposableEffect(Unit) {
            val mainExecutor = ContextCompat.getMainExecutor(activity)
            val analysisExecutor = Executors.newSingleThreadExecutor()
            val scanner = BarcodeScanning.getClient(
                BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build(),
            )
            var provider: ProcessCameraProvider? = null
            var disposed = false
            val deduper = ScanDeduper(now = SystemClock::elapsedRealtime)

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy ->
                val image = proxy.image
                if (image == null || disposed) {
                    proxy.close()
                    return@setAnalyzer
                }
                try {
                    scanner.process(InputImage.fromMediaImage(image, proxy.imageInfo.rotationDegrees))
                        .addOnSuccessListener(mainExecutor) { codes ->
                            val text = codes.firstNotNullOfOrNull { it.rawValue }
                            if (!disposed && text != null && deduper.accept(text)) currentOnScan(text)
                        }
                        .addOnCompleteListener(mainExecutor) { proxy.close() }
                } catch (e: Exception) {
                    proxy.close()
                }
            }

            val future = ProcessCameraProvider.getInstance(activity)
            future.addListener({
                if (disposed) return@addListener
                // No camera or CameraX failed to start: leave the preview empty instead of crashing.
                try {
                    val cameraProvider = future.get()
                    provider = cameraProvider
                    val selector = when {
                        cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                        cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                        else -> return@addListener
                    }
                    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    cameraProvider.unbindAll()
                    camera = cameraProvider.bindToLifecycle(activity, selector, preview, analysis)
                } catch (e: Exception) {
                    camera = null
                }
            }, mainExecutor)

            onDispose {
                disposed = true
                camera = null
                provider?.unbindAll()
                analysis.clearAnalyzer()
                analysisExecutor.shutdown()
                scanner.close()
            }
        }

        LaunchedEffect(camera, torch) {
            camera?.takeIf { it.cameraInfo.hasFlashUnit() }?.cameraControl?.enableTorch(torch)
        }

        AndroidView(factory = { previewView }, modifier = modifier)
    }
}
