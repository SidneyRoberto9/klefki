package dev.sid.klefki.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.sid.klefki.cloud.CloudClient
import dev.sid.klefki.pairing.RelayClient
import dev.sid.klefki.vault.SecureStore
import kotlinx.coroutines.flow.Flow

interface Platform {
    val secureStore: SecureStore
    val biometric: Biometric
    val clipboard: Clipboard
    val camera: CameraAccess
    val qrScanner: QrScannerView
    val qrImage: QrImageReader
    val networkTime: NetworkTime
    val clockSettings: ClockSettings
    val files: Files
    val localPrefs: LocalPrefs
    val screenSecurity: ScreenSecurity
    val relay: RelayClient
    val cloud: CloudClient

    /** Emits each time the device goes from no network to having one; the cloud sync uses it to send what it kept. */
    val networkAvailable: Flow<Unit>
    val deviceName: String
    val isAndroid13OrNewer: Boolean
    val appVersion: String

    /**
     * How long a message the person may need to act on (an Undo) should stay, given the [baseMillis] the design asks for:
     * longer, or without limit, when the system says an accessibility service needs more time.
     */
    fun accessibleTimeoutMillis(baseMillis: Long): Long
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

    /**
     * The clear that is waiting for its deadline. It lives with the clipboard, not with the screen: Android keeps it for the
     * whole process, so a new Activity (the old one was destroyed) still honours a clear the old one scheduled.
     */
    var pendingClear: PendingClear?
}

/** [code] is still to be cleared from the clipboard once the clock (epoch seconds) reaches [deadline]. */
class PendingClear(val code: String, val deadline: Long)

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

/** Lets the user pick a picture (system photo picker, no storage permission) and reads the QR code in it. */
interface QrImageReader {
    suspend fun pick(): QrImageResult
}

sealed interface QrImageResult {
    /** The user closed the picker. */
    data object Canceled : QrImageResult

    /** The picture was read and holds no QR code. */
    data object NoQr : QrImageResult

    /** The picture could not be opened or decoded. */
    data object Unreadable : QrImageResult

    data class Found(val text: String) : QrImageResult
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

    /** Whether the system sets the time automatically (Settings.Global.AUTO_TIME); null when unknown. */
    fun autoTimeEnabled(): Boolean?
}

/** Small device-local numbers that must not travel in the synced vault (reminder dismissals). */
interface LocalPrefs {
    fun getLong(key: String): Long?

    fun putLong(key: String, value: Long)
}

/** A file the user picked: its display name and content. */
class PickedFile(val name: String, val bytes: ByteArray)

/** [Files.open] refused a file over [maxBytes]; it says nothing about the file's format. */
class FileTooLargeException(val maxBytes: Int) : Exception("The chosen file is over $maxBytes bytes.")

interface Files {
    /** True when the file was written; false when the user canceled the picker. Throws when the write fails. */
    suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean

    /** Reads back, through the file API, what the last successful [save] wrote. Throws when it cannot be read. */
    suspend fun readSaved(): ByteArray

    /** Deletes what the last successful [save] wrote (a file that failed verification). Throws when the provider refuses. */
    suspend fun deleteSaved()

    /** The picked file; null when the user canceled. Throws [FileTooLargeException] when it is over the size limit, and any other exception when it cannot be read (no access). */
    suspend fun open(mimes: List<String>): PickedFile?
}

interface ScreenSecurity {
    fun setBlockScreenshots(on: Boolean)
}
