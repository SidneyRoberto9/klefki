package dev.sid.klefki.platform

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
            var last: String? = null

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy ->
                val image = proxy.image
                if (image == null || disposed) {
                    proxy.close()
                    return@setAnalyzer
                }
                scanner.process(InputImage.fromMediaImage(image, proxy.imageInfo.rotationDegrees))
                    .addOnSuccessListener(mainExecutor) { codes ->
                        val text = codes.firstNotNullOfOrNull { it.rawValue }
                        if (!disposed && text != null && text != last) {
                            last = text
                            currentOnScan(text)
                        }
                    }
                    .addOnCompleteListener(mainExecutor) { proxy.close() }
            }

            val future = ProcessCameraProvider.getInstance(activity)
            future.addListener({
                if (disposed) return@addListener
                val cameraProvider = future.get()
                provider = cameraProvider
                val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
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
