package dev.sid.klefki.ui.screens.add

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sid.klefki.model.Account
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.CameraStatus
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.BottomSheet
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ScannerBar
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.components.Viewfinder
import dev.sid.klefki.ui.components.ViewfinderState
import dev.sid.klefki.ui.components.viewfinderHintTop
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal enum class Access { Scanning, Asking, Denied }

internal fun CameraStatus.toAccess() = when (this) {
    CameraStatus.Granted -> Access.Scanning
    CameraStatus.Denied -> Access.Asking
    CameraStatus.DeniedForever -> Access.Denied
}

// Ler QR (frames 3.2 e 3.4). Com a câmera liberada o leitor abre; negada uma vez, o app explica e deixa o sistema
// perguntar; negada de vez (ou depois de um "Não permitir") mostra a tela de câmera negada.
@Composable
fun ScanQrScreen(app: AppState) {
    val access by rememberCameraAccess(app)
    val scan = rememberScanState(app)
    if (access == Access.Denied) {
        Box(Modifier.fillMaxSize()) {
            CameraDenied(app, "Ler QR", "O Klefki precisa da câmera para ler o QR. Libere em Ajustes do aparelho ou digite a chave.") {
                (scan.result as? ScanResult.Invalid)?.let { Banner(it.message, tone = BannerTone.Danger) }
                (scan.result as? ScanResult.Partial)?.let { Banner(it.notice(), tone = BannerTone.Info) }
                Button("Ler QR de uma imagem", scan::pickImage, tone = ButtonTone.Secondary, width = ButtonWidth.Full, icon = IconName.FileUp)
                Button("Digitar chave", { app.replace(Route.EnterKey) }, tone = ButtonTone.Secondary, width = ButtonWidth.Full, icon = IconName.Keyboard)
            }
            ScanResultSheet(app, scan)
        }
    } else {
        Scanner(app, scan, scanning = access == Access.Scanning)
    }
}

internal fun ScanResult.Partial.notice() = "QR $scanned de $size lido. Leia os outros QR da exportação para importar todas as contas."

// O que a leitura de um QR (câmera ou imagem) deixou na tela: a conta à espera de confirmação, a duplicata ou o erro.
@Stable
internal class ScanState(private val app: AppState, private val scope: CoroutineScope) {
    var result by mutableStateOf<ScanResult?>(null)
    var fromImage by mutableStateOf(false)
    private var picking = false

    /** Com uma conta à espera de confirmação os outros QR que passam pela câmera não valem. */
    val busy get() = result is ScanResult.Found || result is ScanResult.Duplicate

    fun onCamera(text: String) {
        if (busy) return
        fromImage = false
        handle(app.add.onScan(text))
    }

    /** Abre o seletor de fotos do sistema e trata o QR da imagem como o da câmera. */
    fun pickImage() {
        if (picking) return
        picking = true
        scope.launch {
            try {
                app.add.onImage(app.external { app.platform.qrImage.pick() })?.let {
                    fromImage = true
                    handle(it)
                }
            } finally {
                picking = false
            }
        }
    }

    private fun handle(r: ScanResult) {
        when (r) {
            is ScanResult.Migration -> {
                app.pendingImport = r.report
                app.push(Route.Import)
            }
            else -> result = r
        }
    }
}

@Composable
internal fun rememberScanState(app: AppState): ScanState {
    val scope = rememberCoroutineScope()
    return remember { ScanState(app, scope) }
}

// O estado da câmera de uma tela de leitura: pede a permissão quando o app ainda pode perguntar e, quem libera
// nos Ajustes, volta ao app com a câmera pronta.
@Composable
internal fun rememberCameraAccess(app: AppState): State<Access> {
    val camera = app.platform.camera
    val access = remember { mutableStateOf(camera.status().toAccess()) }
    val visible by app.visible.collectAsState()
    LaunchedEffect(access.value) {
        if (access.value == Access.Asking) access.value = if (camera.request() == CameraStatus.Granted) Access.Scanning else Access.Denied
    }
    LaunchedEffect(visible) {
        if (visible && access.value == Access.Denied && camera.status() == CameraStatus.Granted) access.value = Access.Scanning
    }
    return access
}

@Composable
private fun Scanner(app: AppState, scan: ScanState, scanning: Boolean) {
    var torch by remember { mutableStateOf(false) }
    val result = scan.result
    val found = result as? ScanResult.Found
    val duplicate = result as? ScanResult.Duplicate

    val state = when {
        !scanning -> ViewfinderState.Off
        result is ScanResult.Invalid -> ViewfinderState.Invalid
        found != null || duplicate != null || result is ScanResult.Partial -> ViewfinderState.Detected
        else -> ViewfinderState.Searching
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(KlefkiColors.camera)) {
        if (scanning) {
            app.platform.qrScanner.Content(Modifier.fillMaxSize(), torch, scan::onCamera)
        }
        Viewfinder(state, if (state == ViewfinderState.Searching) "Aponte para o QR que o serviço mostra" else "")
        if (!scanning) {
            Column(
                Modifier.fillMaxWidth().statusBarsPadding().padding(top = 112.dp, start = KlefkiSpacing.s5, end = KlefkiSpacing.s5),
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
            ) {
                BasicText(
                    "Ler o QR da conta",
                    Modifier.fillMaxWidth().semantics { heading() },
                    style = KlefkiType.lg.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                )
                BasicText("O Klefki usa a câmera só para ler o QR. Nada é gravado nem enviado.", Modifier.fillMaxWidth(), style = KlefkiType.md.copy(color = KlefkiColors.inkDim, textAlign = TextAlign.Center))
            }
        }
        ScannerBar("Ler QR", torchOn = torch, onBack = { app.pop() }, onTorch = { torch = !torch })
        val invalid = result as? ScanResult.Invalid
        if (invalid != null) {
            Banner(
                invalid.message,
                Modifier.align(Alignment.TopCenter).padding(horizontal = KlefkiSpacing.s4).offset(y = viewfinderHintTop(maxHeight)),
                tone = BannerTone.Danger,
            )
        }
        (result as? ScanResult.Partial)?.let {
            Banner(
                it.notice(),
                Modifier.align(Alignment.TopCenter).padding(horizontal = KlefkiSpacing.s4).offset(y = viewfinderHintTop(maxHeight)),
                tone = BannerTone.Info,
            )
        }
        if (found == null && duplicate == null) {
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Button("Ler QR de uma imagem", scan::pickImage, tone = ButtonTone.Secondary, icon = IconName.FileUp)
                if (scanning) Button("Sem QR? Digitar chave", { app.replace(Route.EnterKey) }, tone = ButtonTone.Secondary, icon = IconName.Keyboard)
            }
        }
        ScanResultSheet(app, scan)
    }
}

// A conta encontrada à espera de "Salvar conta", ou o aviso de duplicata (frame 3.4); a mesma para a câmera e a imagem.
@Composable
private fun ScanResultSheet(app: AppState, scan: ScanState) {
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val result = scan.result
    val found = result as? ScanResult.Found
    val duplicate = result as? ScanResult.Duplicate
    if (found != null) {
        val p = found.account
        BottomSheet("Conta encontrada", onDismiss = { scan.result = null }, scrim = false) {
            ListItem(p.displayName, supporting = p.label.takeIf { p.issuer.isNotBlank() && it.isNotBlank() }, icon = { ServiceIcon(p.issuer.ifBlank { p.label }) })
            BasicText(
                "TOTP · ${p.params.periodSeconds} s · ${p.params.digits} dígitos · ${p.params.algorithm.label}",
                Modifier.padding(start = 72.dp, end = KlefkiSpacing.s4),
                style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
            )
            if (scan.fromImage) {
                BasicText(
                    "Apague a imagem depois: o QR guarda o segredo da conta.",
                    Modifier.padding(start = 72.dp, end = KlefkiSpacing.s4, top = KlefkiSpacing.s1),
                    style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
                )
            }
            Column(Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s4), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
                Button(
                    "Salvar conta",
                    {
                        saving = true
                        scope.launch {
                            val failed = app.saveNew(p) { existing -> scan.result = ScanResult.Duplicate(p, existing) }
                            if (failed != null) scan.result = ScanResult.Invalid(failed)
                            saving = false
                        }
                    },
                    width = ButtonWidth.Full,
                    state = if (saving) ButtonState.Loading else ButtonState.Rest,
                )
                Button("Ler outro QR", { scan.result = null }, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
            }
        }
    }
    if (duplicate != null) {
        DuplicateDialog(
            duplicate.account,
            duplicate.existing,
            app,
            onDismiss = { scan.result = null },
            onFailed = { scan.result = ScanResult.Invalid(SAVE_FAILED) },
        )
    }
}

// "<conta> já está salva" (frame 3.4, quinta coluna). Serve também ao formulário de digitar chave.
@Composable
internal fun DuplicateDialog(p: ParsedAccount, existing: Account, app: AppState, onDismiss: () -> Unit, onFailed: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val name = listOf(p.issuer, p.label).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { p.displayName }
    fun run(verb: String, action: suspend () -> String?) {
        busy = true
        scope.launch {
            try {
                app.finishAdd(p, verb, action())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailed()
            }
            busy = false
        }
    }
    Dialog(
        "$name já está salva",
        onDismiss = onDismiss,
        actions = {
            val state = if (busy) ButtonState.Disabled else ButtonState.Rest
            Button("Manter as duas", { run("adicionada") { app.add.keepBoth(p) } }, tone = ButtonTone.Ghost, state = state)
            Button("Substituir", { run("atualizada") { app.add.replace(existing, p); existing.id } }, tone = ButtonTone.Danger, state = state)
        },
    ) {
        BasicText(
            "Substituir troca o segredo da conta salva. Manter as duas cria outra entrada com o mesmo nome.",
            style = KlefkiType.md.copy(color = KlefkiColors.inkDim),
        )
    }
}

// Câmera negada (frames 3.4 e 6.10): o motivo, o caminho para liberar e, em [secondary], a saída que a tela oferece.
@Composable
internal fun CameraDenied(app: AppState, title: String, body: String, secondary: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        TopBar(title = title, onBack = { app.pop() })
        Column(
            Modifier.weight(1f).padding(start = KlefkiSpacing.s5, end = KlefkiSpacing.s5, bottom = 64.dp),
            verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .padding(bottom = KlefkiSpacing.s2)
                    .size(64.dp)
                    .background(KlefkiColors.surface2, RoundedCornerShape(KlefkiShapes.card))
                    .border(1.dp, KlefkiColors.line, RoundedCornerShape(KlefkiShapes.card)),
                contentAlignment = Alignment.Center,
            ) { KIcon(IconName.CameraOff, tint = KlefkiColors.inkDim) }
            BasicText(
                "Sem acesso à câmera",
                Modifier.semantics { heading() },
                style = KlefkiType.lg.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
            )
            BasicText(body, style = KlefkiType.md.copy(color = KlefkiColors.inkDim, textAlign = TextAlign.Center))
            Column(Modifier.padding(top = KlefkiSpacing.s4), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3)) {
                Button("Abrir ajustes", { app.platform.camera.openAppSettings() }, width = ButtonWidth.Full, icon = IconName.Settings)
                secondary()
            }
        }
    }
}
