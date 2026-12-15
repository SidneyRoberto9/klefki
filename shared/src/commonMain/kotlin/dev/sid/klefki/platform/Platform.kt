package dev.sid.klefki.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.sid.klefki.vault.SecureStore

interface Platform {
    val secureStore: SecureStore
    val biometric: Biometric
    val clipboard: Clipboard
    val camera: CameraAccess
    val qrScanner: QrScannerView
    val networkTime: NetworkTime
    val clockSettings: ClockSettings
    val files: Files
    val screenSecurity: ScreenSecurity
    val deviceName: String
    val isAndroid13OrNewer: Boolean
    val appVersion: String
}

interface Biometric {
    suspend fun authenticate(title: String, subtitle: String): AuthResult

    /** Opens the system security settings so the user can set a screen lock. */
    fun openSecuritySettings()
}

sealed interface AuthResult {
    data object Success : AuthResult
    data object Canceled : AuthResult
    data object NoDeviceCredential : AuthResult
    data class Error(val message: String) : AuthResult
}

interface Clipboard {
    fun copySensitive(text: String)

    /**
     * Clears the clipboard only if its primary clip is still the one copied by [copySensitive] with [text].
     * Call it while the window has focus: Android 10+ returns a null clip to unfocused apps, so nothing is cleared.
     */
    fun clearIfStill(text: String)
}

interface CameraAccess {
    fun status(): CameraStatus
    suspend fun request(): CameraStatus
    fun openAppSettings()
}

enum class CameraStatus { Granted, Denied, DeniedForever }

fun interface QrScannerView {
    @Composable
    fun Content(modifier: Modifier, torch: Boolean, onScan: (String) -> Unit)
}

interface NetworkTime {
    /** Network time minus system time, in whole seconds; null when unavailable. */
    fun offsetSeconds(): Long?
}

interface ClockSettings {
    /** Opens the system date and time settings. */
    fun openDateSettings()

    /** Local time zone offset from UTC at [epochSeconds], in seconds. */
    fun utcOffsetSeconds(epochSeconds: Long): Int
}

interface Files {
    /** True when the file was written; false on cancel or failure. */
    suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean

    /** Bytes of the picked file; null on cancel or failure. */
    suspend fun open(mimes: List<String>): ByteArray?
}

interface ScreenSecurity {
    fun setBlockScreenshots(on: Boolean)
}
