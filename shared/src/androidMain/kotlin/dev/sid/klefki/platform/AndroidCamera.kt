package dev.sid.klefki.platform

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun resolveCameraStatus(granted: Boolean, askedBefore: Boolean, showRationale: Boolean): CameraStatus = when {
    granted -> CameraStatus.Granted
    askedBefore && !showRationale -> CameraStatus.DeniedForever
    else -> CameraStatus.Denied
}

/** Must be created in `Activity.onCreate`: it registers an ActivityResult launcher. */
class AndroidCamera(private val activity: FragmentActivity) : CameraAccess {
    private val prefs = activity.getSharedPreferences("klefki_camera", FragmentActivity.MODE_PRIVATE)
    private var pending: CompletableDeferred<Unit>? = null
    private val launcher = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        pending?.complete(Unit)
    }

    override fun status(): CameraStatus = resolveCameraStatus(
        granted = ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        askedBefore = prefs.getBoolean(ASKED, false),
        showRationale = activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA),
    )

    override suspend fun request(): CameraStatus {
        if (status() == CameraStatus.Granted) return CameraStatus.Granted
        prefs.edit().putBoolean(ASKED, true).apply()
        pending?.complete(Unit)
        val done = CompletableDeferred<Unit>().also { pending = it }
        withContext(Dispatchers.Main.immediate) { launcher.launch(Manifest.permission.CAMERA) }
        done.await()
        return status()
    }

    override fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // No settings app to open; nothing else to do.
        }
    }

    private companion object {
        const val ASKED = "asked"
    }
}
