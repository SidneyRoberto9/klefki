package dev.sid.klefki.platform

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Must be created in `Activity.onCreate`: it registers an ActivityResult launcher. The system photo picker needs no storage permission. */
class AndroidQrImage(private val activity: FragmentActivity) : QrImageReader {
    private var pending: CompletableDeferred<Uri?>? = null

    private val launcher = activity.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { pending?.complete(it) }

    override suspend fun pick(): QrImageResult {
        val uri = withContext(Dispatchers.Main.immediate) {
            pending?.complete(null)
            val deferred = CompletableDeferred<Uri?>().also { pending = it }
            try {
                launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                deferred
            } catch (e: ActivityNotFoundException) {
                null
            }
        }?.let {
            try {
                it.await()
            } catch (e: CancellationException) {
                it.cancel()
                throw e
            }
        } ?: return QrImageResult.Canceled
        return decode(uri)
    }

    private suspend fun decode(uri: Uri): QrImageResult {
        val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        return try {
            val image = InputImage.fromFilePath(activity, uri)
            val codes = suspendCancellableCoroutine { cont ->
                scanner.process(image)
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.resumeWithException(it) }
            }
            codes.firstNotNullOfOrNull { it.rawValue }?.let { QrImageResult.Found(it) } ?: QrImageResult.NoQr
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            QrImageResult.Unreadable
        } finally {
            scanner.close()
        }
    }
}
