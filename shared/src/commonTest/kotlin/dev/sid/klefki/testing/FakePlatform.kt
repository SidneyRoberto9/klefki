package dev.sid.klefki.testing

import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.platform.Biometric
import dev.sid.klefki.platform.CameraAccess
import dev.sid.klefki.platform.CameraStatus
import dev.sid.klefki.platform.Clipboard
import dev.sid.klefki.platform.Files
import dev.sid.klefki.platform.NetworkTime
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.platform.QrScannerView
import dev.sid.klefki.platform.ScreenSecurity
import dev.sid.klefki.vault.SecureStore
import kotlinx.coroutines.CompletableDeferred

// Duplo de teste reutilizável da Platform: tudo em memória, com o que cada teste precisa observar exposto.
class FakeSecureStore(var bytes: ByteArray? = null) : SecureStore {
    var writes = 0

    override suspend fun read() = bytes

    override suspend fun write(bytes: ByteArray) {
        writes++
        this.bytes = bytes
    }
}

class FakeClipboard : Clipboard {
    val copied = mutableListOf<String>()
    val cleared = mutableListOf<String>()

    override fun copySensitive(text: String) {
        copied += text
    }

    override fun clearIfStill(text: String) {
        cleared += text
    }
}

class FakeBiometric(var result: AuthResult = AuthResult.Success) : Biometric {
    var settingsOpened = 0
    val prompts = mutableListOf<Pair<String, String>>()

    /** true = o prompt fica aberto até [complete] ou até ser cancelado (a folha do sistema na tela). */
    var hold = false
    private var gate: CompletableDeferred<AuthResult>? = null

    fun complete(r: AuthResult) {
        gate?.complete(r)
    }

    override suspend fun authenticate(title: String, subtitle: String): AuthResult {
        prompts += title to subtitle
        if (hold) return CompletableDeferred<AuthResult>().also { gate = it }.await()
        return result
    }

    override fun openSecuritySettings() {
        settingsOpened++
    }
}

class FakeCameraAccess(var status: CameraStatus = CameraStatus.Granted) : CameraAccess {
    override fun status() = status

    override suspend fun request() = status

    override fun openAppSettings() = Unit
}

class FakeNetworkTime(var offset: Long? = null) : NetworkTime {
    override fun offsetSeconds() = offset
}

class FakeFiles : Files {
    val saved = mutableListOf<Triple<String, String, ByteArray>>()
    var toOpen: ByteArray? = null

    override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean {
        saved += Triple(suggestedName, mime, bytes)
        return true
    }

    override suspend fun open(mimes: List<String>) = toOpen
}

class FakeScreenSecurity : ScreenSecurity {
    var blocked = true

    override fun setBlockScreenshots(on: Boolean) {
        blocked = on
    }
}

class FakePlatform(
    override val secureStore: FakeSecureStore = FakeSecureStore(),
    override val biometric: FakeBiometric = FakeBiometric(),
    override val clipboard: FakeClipboard = FakeClipboard(),
    override val camera: FakeCameraAccess = FakeCameraAccess(),
    override val networkTime: FakeNetworkTime = FakeNetworkTime(),
    override val files: FakeFiles = FakeFiles(),
    override val screenSecurity: FakeScreenSecurity = FakeScreenSecurity(),
    override val deviceName: String = "Pixel de teste",
    override val isAndroid13OrNewer: Boolean = true,
) : Platform {
    override val qrScanner = QrScannerView { _, _, _ -> }
}
