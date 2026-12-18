package dev.sid.klefki.ui.screens.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.style.TextAlign
import dev.sid.klefki.cloud.RecoveryCode
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.IconButton
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.ProgressBar
import dev.sid.klefki.ui.components.TextField
import dev.sid.klefki.ui.components.TextFieldState
import dev.sid.klefki.ui.components.TextFieldVariant
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val FIELD_LINES = 4

// Restaurar da nuvem (frames 6.16 e 6.18): as 12 palavras num campo só, conferidas no celular antes de qualquer pedido
// (palavra fora da lista diz a posição; as 12 existentes mas fora de ordem dizem que não conferem). Se este celular já
// salva em outro código, "Trocar de nuvem?" pede o aceite antes de baixar. Ao terminar, volta à lista com o recado.
@Composable
fun RestoreCloudScreen(app: AppState) {
    val state = app.cloudUi
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<RestoreFailure?>(null) }
    var switching by remember { mutableStateOf(false) }
    // Cofre ilegível (vindo da importação, por cima do bloqueio): a nuvem entra no lugar dele e abre os códigos.
    val recovering = remember { !app.repo.writable }
    val check = remember(text) { state.checkWords(text) }
    val ready = check.ready && !busy

    fun restore() {
        if (busy) return
        scope.launch {
            busy = true
            failure = null
            val before = app.repo.vault.value.accounts.map { it.id }.toSet()
            try {
                app.cloud.restore(RecoveryCode.parse(text))
                val after = app.repo.vault.value.accounts.map { it.id }
                app.codes.pendingToast.value = state.restoredText(after.size, after.count { it !in before })
                if (!recovering) {
                    app.popTo(Route.Codes)
                } else if (app.route.value == Route.CloudRestore) {
                    // Bloquear enquanto restaurava derrubou esta tela: não reabre os códigos por cima do bloqueio.
                    // FLAG_SECURE nasce ligado; o ajuste que veio da nuvem passa a valer, como depois de desbloquear.
                    app.platform.screenSecurity.setBlockScreenshots(app.repo.vault.value.settings.blockScreenshots)
                    app.openCodes()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = state.restoreFailure(e)
            } finally {
                busy = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            TopBar("Restaurar da nuvem", onBack = { if (!busy) app.pop() })
            if (busy) ProgressBar(null, Modifier.padding(horizontal = KlefkiSpacing.s4))
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s5),
            ) {
                when (val f = failure) {
                    RestoreFailure.Offline -> Banner("Sem conexão. As palavras continuam aqui; tente quando a rede voltar.", tone = BannerTone.Info)
                    is RestoreFailure.Reason -> Banner(f.text, tone = BannerTone.Danger)
                    null -> when {
                        recovering -> Banner("Não foi possível abrir as contas deste aparelho. As da nuvem entram no lugar delas.", tone = BannerTone.Warn)
                        !busy && check.error == null -> Banner("As contas deste celular continuam. As da nuvem entram junto.", tone = BannerTone.Info)
                    }
                }
                TextField(
                    text,
                    { text = it; failure = null },
                    "Código de recuperação",
                    state = when {
                        busy -> TextFieldState.Disabled
                        check.error != null -> TextFieldState.Error
                        else -> TextFieldState.Rest
                    },
                    variant = TextFieldVariant.Words,
                    helper = check.error ?: "${check.count} de ${RecoveryCode.WORDS} palavras",
                    minLines = FIELD_LINES,
                    action = {
                        IconButton(IconName.Paste, "Colar", { clipboard.getText()?.text?.let { text = it; failure = null } })
                    },
                )
            }
            Footer {
                // O desenho mostra a dica só sem erro; com erro ela fica invisível e sem semântica, para o botão não pular.
                val hint = failure == null && check.error == null
                BasicText(
                    "Cole do arquivo $CODE_FILE ou digite, separando por espaço.",
                    Modifier.fillMaxWidth().alpha(if (hint) 1f else 0f).then(if (hint) Modifier else Modifier.clearAndSetSemantics {}),
                    style = KlefkiType.xs.copy(color = KlefkiColors.inkFaint, textAlign = TextAlign.Center),
                )
                Button(
                    when {
                        busy -> "Restaurando"
                        failure != null -> "Tentar de novo"
                        else -> "Restaurar"
                    },
                    {
                        if (state.switchesCloud(app.repo.vault.value.cloud, text)) switching = true else restore()
                    },
                    width = ButtonWidth.Full,
                    state = if (busy) ButtonState.Loading else if (check.ready) ButtonState.Rest else ButtonState.Disabled,
                    icon = if (failure != null && !busy) IconName.Refresh else IconName.Cloud,
                )
            }
        }
        if (switching) {
            Dialog(
                "Trocar de nuvem?",
                onDismiss = { switching = false },
                actions = {
                    Button("Cancelar", { switching = false }, tone = ButtonTone.Ghost)
                    Button("Trocar e juntar", { switching = false; restore() })
                },
            ) {
                BasicText(
                    "Este celular já salva na nuvem de outro código. As contas daquela nuvem se juntam às daqui e o celular passa a salvar no código novo. A nuvem antiga fica no servidor, intacta.",
                    style = KlefkiType.md.copy(color = KlefkiColors.inkDim),
                )
            }
        }
    }
}
