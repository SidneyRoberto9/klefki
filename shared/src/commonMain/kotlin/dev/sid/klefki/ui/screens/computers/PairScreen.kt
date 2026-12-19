package dev.sid.klefki.ui.screens.computers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.ScannerBar
import dev.sid.klefki.ui.components.Viewfinder
import dev.sid.klefki.ui.components.ViewfinderState
import dev.sid.klefki.ui.screens.add.Access
import dev.sid.klefki.ui.screens.add.CameraDenied
import dev.sid.klefki.ui.screens.add.rememberCameraAccess
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.launch

private const val TITLE = "Parear computador"

// Protocolo v2: o código que a extensão mostra; só "Confirmar" deixa o pareamento concluir.
@Composable
private fun ConfirmCode(code: String, answer: (Boolean) -> Unit, modifier: Modifier) = Column(
    modifier
        .fillMaxWidth()
        .background(KlefkiColors.surface, RoundedCornerShape(topStart = KlefkiShapes.card, topEnd = KlefkiShapes.card))
        .navigationBarsPadding()
        .padding(KlefkiSpacing.s5)
        .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
    verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
) {
    BasicText(
        "Confira se o código no computador é o mesmo",
        Modifier.fillMaxWidth().semantics { heading() },
        style = KlefkiType.lg.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
    )
    BasicText(code, Modifier.fillMaxWidth(), style = KlefkiType.code.copy(color = KlefkiColors.ink, textAlign = TextAlign.Center))
    Button("Confirmar", { answer(true) }, width = ButtonWidth.Full)
    Button("Cancelar", { answer(false) }, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
}

// Parear computador (frames 6.8 e 6.10): lê o QR do popup da extensão. Mesmo leitor e mesma permissão de câmera
// de "Ler QR"; o erro (QR de outra coisa, expirado, sem conexão) aparece no lugar da dica, com as marcas em danger.
@Composable
fun PairScreen(app: AppState) {
    val access by rememberCameraAccess(app)
    LaunchedEffect(Unit) { app.computers.reset() }
    if (access == Access.Denied) {
        CameraDenied(app, TITLE, "O Klefki precisa da câmera para ler o QR da extensão. Libere em Ajustes do aparelho.")
    } else {
        Scanner(app, scanning = access == Access.Scanning)
    }
}

@Composable
private fun Scanner(app: AppState, scanning: Boolean) {
    val state = app.computers
    val status by state.status.collectAsState()
    var torch by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val failed = status as? PairStatus.Failed

    Box(Modifier.fillMaxSize().background(KlefkiColors.camera)) {
        if (scanning) {
            app.platform.qrScanner.Content(Modifier.fillMaxSize(), torch) { text -> scope.launch { state.onScan(text) } }
        }
        val finder = when {
            !scanning -> ViewfinderState.Off
            failed != null -> ViewfinderState.Invalid
            status == PairStatus.Scanning -> ViewfinderState.Searching
            else -> ViewfinderState.Detected
        }
        val hint = when {
            failed != null -> failed.message
            status == PairStatus.Scanning -> "Aponte para o QR no popup da extensão"
            status is PairStatus.Confirm -> ""
            else -> "Pareando…"
        }
        Viewfinder(finder, if (scanning) hint else "")
        if (!scanning) {
            Column(
                Modifier.fillMaxWidth().statusBarsPadding().padding(top = 112.dp, start = KlefkiSpacing.s5, end = KlefkiSpacing.s5),
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
            ) {
                BasicText(
                    "Ler o QR da extensão",
                    Modifier.fillMaxWidth().semantics { heading() },
                    style = KlefkiType.lg.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                )
                BasicText("O Klefki usa a câmera só para ler o QR do popup da extensão.", Modifier.fillMaxWidth(), style = KlefkiType.md.copy(color = KlefkiColors.inkDim, textAlign = TextAlign.Center))
            }
        }
        ScannerBar(TITLE, torchOn = torch, onBack = { app.pop() }, onTorch = { torch = !torch })
        (status as? PairStatus.Confirm)?.let { ConfirmCode(it.code, state::confirmCode, Modifier.align(Alignment.BottomCenter)) }
        if (failed?.retry == true) {
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 32.dp)) {
                Button("Tentar de novo", { scope.launch { state.retry() } }, tone = ButtonTone.Secondary, icon = IconName.Refresh)
            }
        }
    }
}
