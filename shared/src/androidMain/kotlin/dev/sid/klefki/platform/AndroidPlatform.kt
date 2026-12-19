package dev.sid.klefki.platform

import android.os.Build
import android.provider.Settings
import androidx.fragment.app.FragmentActivity
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import dev.sid.klefki.cloud.CloudClient
import dev.sid.klefki.cloud.KtorCloudClient
import dev.sid.klefki.pairing.KtorRelayClient
import dev.sid.klefki.pairing.RelayClient
import dev.sid.klefki.vault.AndroidSecureStore
import dev.sid.klefki.vault.SecureStore

/** Create in `Activity.onCreate`: camera and file services register ActivityResult launchers. */
class AndroidPlatform(activity: FragmentActivity) : Platform, AutoCloseable {
    override val secureStore: SecureStore = AndroidSecureStore(activity.applicationContext)
    override val biometric: Biometric = AndroidBiometric(activity)
    override val clipboard: Clipboard = AndroidClipboard(activity.applicationContext)
    override val camera: CameraAccess = AndroidCamera(activity)
    override val qrScanner: QrScannerView = AndroidQrScanner(activity)
    override val qrImage: QrImageReader = AndroidQrImage(activity)
    override val networkTime: NetworkTime = AndroidNetworkTime()
    override val clockSettings: ClockSettings = AndroidClockSettings(activity.applicationContext)
    override val files: Files = AndroidFiles(activity)
    override val localPrefs: LocalPrefs = AndroidLocalPrefs(activity.applicationContext)
    override val screenSecurity: ScreenSecurity = AndroidScreenSecurity(activity)
    private val http = HttpClient(OkHttp)
    override val relay: RelayClient = KtorRelayClient(http)
    override val cloud: CloudClient = KtorCloudClient(http)
    override val networkAvailable = networkAvailable(activity.applicationContext)

    /** Frees the HTTP client and the files helper scope; call when the Activity is really finishing. */
    override fun close() {
        http.close()
        (files as AndroidFiles).close()
    }

    override val deviceName: String =
        Settings.Global.getString(activity.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() }
            ?: Build.MODEL
    override val isAndroid13OrNewer: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    override val appVersion: String =
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()
}
