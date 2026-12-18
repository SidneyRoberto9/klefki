package dev.sid.klefki.ui.screens.lock

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.components.AppMark
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.BottomActionBar
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.CodeDigits
import dev.sid.klefki.ui.components.CodeState
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType

// Frames 2.1 e 2.2. A folha de biometria e o PIN são do sistema: aqui só o que fica atrás dela (marca, nome, código
// oculto, frase), o botão "Desbloquear" quando o prompt é cancelado e a tela de aparelho sem bloqueio.
// Com a folha aberta o conteúdo sobe 330dp para ficar acima dela, como no frame.
@Composable
fun LockScreen(app: AppState) {
    val state = app.lock
    val ui by state.ui.collectAsState()
    val visible by app.visible.collectAsState()
    LaunchedEffect(visible) { if (visible) state.autoPrompt() }

    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(bottom = if (ui == LockUi.Prompting) SHEET_HEIGHT else 0.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.padding(horizontal = KlefkiSpacing.s5),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
            ) {
                AppMark(Modifier.padding(bottom = KlefkiSpacing.s2))
                BasicText(
                    "Klefki",
                    Modifier.semantics { heading() },
                    style = KlefkiType.xl.copy(color = KlefkiColors.ink, textAlign = TextAlign.Center),
                )
                when (val current = ui) {
                    LockUi.NoCredential -> Message("Defina um bloqueio de tela no Android para proteger os códigos. Sem ele, qualquer pessoa com o aparelho vê os códigos.")
                    LockUi.Unavailable -> Banner(
                        "Não foi possível ler as contas agora. Tente de novo em instantes. Nada foi apagado.",
                        Modifier.padding(top = KlefkiSpacing.s2),
                        tone = BannerTone.Warn,
                    )
                    LockUi.Corrupt -> Banner(
                        "Não foi possível abrir as contas deste aparelho. Nada foi apagado.",
                        Modifier.padding(top = KlefkiSpacing.s2),
                        tone = BannerTone.Danger,
                    )
                    LockUi.UnsupportedVersion -> Banner(
                        "Atualize o app para abrir as contas deste aparelho. Elas foram salvas por uma versão mais nova do Klefki. Nada foi apagado.",
                        Modifier.padding(top = KlefkiSpacing.s2),
                        tone = BannerTone.Warn,
                    )
                    else -> {
                        LockedCode()
                        Message(if (current is LockUi.Failed) current.message else "Desbloqueie para ver os códigos")
                    }
                }
            }
        }
        when (ui) {
            LockUi.Canceled -> BottomActionBar { Button("Desbloquear", state::unlock, width = ButtonWidth.Full) }
            is LockUi.Failed -> BottomActionBar { Button("Tentar de novo", state::unlock, width = ButtonWidth.Full) }
            LockUi.NoCredential -> BottomActionBar {
                Button("Abrir ajustes de segurança", state::openSecuritySettings, width = ButtonWidth.Full, icon = IconName.Settings)
                Button("Continuar sem bloqueio", state::continueWithoutLock, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
            }
            // Ler de novo vem primeiro quando a falha pode passar; com o arquivo ilegível, restaurar vem primeiro.
            LockUi.Unavailable -> BottomActionBar {
                Button("Tentar de novo", state::retry, width = ButtonWidth.Full, icon = IconName.Refresh)
                Button("Importar backup", state::importBackup, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
            }
            LockUi.Corrupt -> BottomActionBar {
                Button("Importar backup", state::importBackup, width = ButtonWidth.Full, icon = IconName.FileUp)
                Button("Tentar de novo", state::retry, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
            }
            LockUi.Prompting, LockUi.UnsupportedVersion -> Unit
        }
    }
}

private val SHEET_HEIGHT = 330.dp

@Composable
private fun LockedCode() {
    Box(Modifier.padding(vertical = KlefkiSpacing.s1).clearAndSetSemantics { contentDescription = "Códigos bloqueados" }) {
        CodeDigits("000000", CodeState.Hidden)
    }
}

@Composable
private fun Message(text: String) {
    BasicText(text, style = KlefkiType.md.copy(color = KlefkiColors.inkDim, textAlign = TextAlign.Center))
}
