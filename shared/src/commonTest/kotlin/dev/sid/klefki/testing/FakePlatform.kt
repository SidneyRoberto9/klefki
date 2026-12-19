package dev.sid.klefki.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.platform.Biometric
import dev.sid.klefki.platform.CameraAccess
import dev.sid.klefki.platform.CameraStatus
import dev.sid.klefki.platform.Clipboard
import dev.sid.klefki.platform.ClockSettings
import dev.sid.klefki.platform.Files
import dev.sid.klefki.platform.LocalPrefs
import dev.sid.klefki.platform.NetworkTime
import dev.sid.klefki.platform.PendingClear
import dev.sid.klefki.platform.PickedFile
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.platform.QrImageReader
import dev.sid.klefki.platform.QrImageResult
import dev.sid.klefki.platform.QrScannerView
import dev.sid.klefki.platform.ScreenSecurity
import dev.sid.klefki.vault.SecureStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow

// Duplo de teste reutilizável da Platform: tudo em memória, com o que cada teste precisa observar exposto.
class FakeSecureStore(var bytes: ByteArray? = null) : SecureStore {
    var writes = 0

    /** Quando não nulo, a gravação espera por ele (um disco lento: a tela fica "salvando"). */
    var gate: CompletableDeferred<Unit>? = null

    /** Quando não nulo, a leitura lança esta exceção (Keystore indisponível, chave perdida, IO). */
    var readError: Exception? = null

    override suspend fun read(): ByteArray? {
        readError?.let { throw it }
        return bytes
    }

    /** true = a gravação falha (disco cheio). */
    var failWrites = false

    /** Cópias guardadas por [quarantine], da mais antiga à mais nova. */
    val quarantined = mutableListOf<ByteArray>()

    /** true = a quarentena falha. */
    var failQuarantine = false

    override suspend fun quarantine() {
        if (failQuarantine) error("Não foi possível guardar a cópia.")
        bytes?.let { quarantined += it.copyOf() }
    }

    override suspend fun readQuarantined(): ByteArray? = quarantined.lastOrNull()

    override suspend fun write(bytes: ByteArray) {
        gate?.await()
        if (failWrites) error("Não foi possível gravar.")
        writes++
        this.bytes = bytes
    }
}

class FakeClipboard : Clipboard {
    val copied = mutableListOf<String>()
    val cleared = mutableListOf<String>()
    override var pendingClear: PendingClear? = null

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
    var requests = 0
    var settingsOpened = 0

    /** O que o diálogo de permissão do sistema responde; null = usa [status]. */
    var answer: CameraStatus? = null

    /** true = o diálogo do sistema fica aberto até [complete]. */
    var hold = false
    private var gate: CompletableDeferred<CameraStatus>? = null

    fun complete(result: CameraStatus) {
        gate?.complete(result)
    }

    override fun status() = status

    override suspend fun request(): CameraStatus {
        requests++
        if (hold) status = CompletableDeferred<CameraStatus>().also { gate = it }.await()
        else status = answer ?: status
        return status
    }

    override fun openAppSettings() {
        settingsOpened++
    }
}

/** A câmera de mentira: guarda o que a tela passou e deixa o teste "ler" um QR com [scan]. */
class FakeQrScanner : QrScannerView {
    var shown = false
    var torch = false
    private var onScan: (String) -> Unit = {}

    fun scan(text: String) = onScan(text)

    @Composable
    override fun Content(modifier: Modifier, torch: Boolean, onScan: (String) -> Unit) {
        this.torch = torch
        this.onScan = onScan
        DisposableEffect(Unit) {
            shown = true
            onDispose { shown = false }
        }
    }
}

/** O seletor de imagem de mentira: devolve [result] (o que o usuário escolheu) e conta quantas vezes abriu. */
class FakeQrImage(var result: QrImageResult = QrImageResult.Canceled) : QrImageReader {
    var picks = 0

    /** Quando não nulo, o seletor fica aberto até este ser completado; [waiting] avisa que chegou lá. */
    var gate: CompletableDeferred<Unit>? = null
    val waiting = CompletableDeferred<Unit>()

    override suspend fun pick(): QrImageResult {
        picks++
        gate?.let {
            waiting.complete(Unit)
            it.await()
        }
        return result
    }
}

class FakeNetworkTime(var offset: Long? = null) : NetworkTime {
    /** Quando não nulo, a leitura lança (o serviço de hora do sistema falhou). */
    var error: Exception? = null

    override fun offsetSeconds() = error?.let { throw it } ?: offset
}

class FakeClockSettings(var utcOffsetSeconds: Int = 0) : ClockSettings {
    var opened = 0

    override fun openDateSettings() {
        opened++
    }

    override fun utcOffsetSeconds(epochSeconds: Long) = utcOffsetSeconds

    /** What Settings.Global.AUTO_TIME reads; null = unknown. */
    var autoTime: Boolean? = null

    override fun autoTimeEnabled() = autoTime
}

class FakeLocalPrefs : LocalPrefs {
    val values = mutableMapOf<String, Long>()

    override fun getLong(key: String) = values[key]

    override fun putLong(key: String, value: Long) {
        values[key] = value
    }
}

class FakeFiles : Files {
    val saved = mutableListOf<Triple<String, String, ByteArray>>()

    /** O que o seletor de arquivos devolve; null = o usuário cancelou. */
    var toOpen: PickedFile? = null

    /** false = o usuário cancelou o seletor ao salvar. */
    var saveResult = true

    /** Quando não nulo, a gravação lança (disco cheio). */
    var saveError: Exception? = null

    /** Quando não nulo, abrir o arquivo escolhido lança (grande demais ou ilegível). */
    var openError: Exception? = null

    /** Quando não nulo, o seletor fica aberto até este ser completado (a tela do sistema na frente do app). */
    var gate: CompletableDeferred<Unit>? = null

    /** Completa quando uma chamada chega ao [gate]: o teste sabe que o seletor está "aberto". */
    val waiting = CompletableDeferred<Unit>()

    private suspend fun passGate() {
        val g = gate ?: return
        waiting.complete(Unit)
        g.await()
    }

    override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean {
        passGate()
        saveError?.let { throw it }
        if (!saveResult) return false
        saved += Triple(suggestedName, mime, bytes)
        return true
    }

    /** Quando não nulo, o provedor devolve só esse tanto de bytes ao reler (arquivo truncado). */
    var truncateTo: Int? = null

    override suspend fun readSaved(): ByteArray = saved.last().third.let { b -> truncateTo?.let { b.copyOf(minOf(it, b.size)) } ?: b }

    /** Quando não nulo, apagar o arquivo salvo lança (o provedor recusa). */
    var deleteError: Exception? = null

    override suspend fun deleteSaved() {
        deleteError?.let { throw it }
        saved.removeLastOrNull()
    }

    override suspend fun open(mimes: List<String>): PickedFile? {
        passGate()
        openError?.let { throw it }
        return toOpen
    }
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
    override val clockSettings: FakeClockSettings = FakeClockSettings(),
    override val files: FakeFiles = FakeFiles(),
    override val localPrefs: FakeLocalPrefs = FakeLocalPrefs(),
    override val screenSecurity: FakeScreenSecurity = FakeScreenSecurity(),
    override val qrScanner: FakeQrScanner = FakeQrScanner(),
    override val qrImage: FakeQrImage = FakeQrImage(),
    override val relay: FakeRelayClient = FakeRelayClient(),
    override val cloud: FakeCloudClient = FakeCloudClient(),
    override val networkAvailable: MutableSharedFlow<Unit> = MutableSharedFlow(extraBufferCapacity = 1),
    override val deviceName: String = "Pixel de teste",
    override val isAndroid13OrNewer: Boolean = true,
    override val appVersion: String = "1.0.0",
    /** What the accessibility settings make of a timeout; the default leaves it alone. */
    private val accessibleTimeout: (Long) -> Long = { it },
) : Platform {
    override fun accessibleTimeoutMillis(baseMillis: Long) = accessibleTimeout(baseMillis)
}
