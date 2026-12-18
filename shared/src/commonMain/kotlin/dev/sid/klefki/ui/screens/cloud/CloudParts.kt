package dev.sid.klefki.ui.screens.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonImpl
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.Snackbar
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SNACKBAR_MILLIS = 3_000L
private const val MINUTE_MILLIS = 60_000L
private const val SAVE_FAILED = "Não foi possível salvar o arquivo."

// Telas com as 12 palavras: as capturas ficam bloqueadas à força e o ajuste do usuário volta ao sair (como "Mostrar segredo").
@Composable
internal fun BlockCaptures(app: AppState) = DisposableEffect(Unit) {
    app.platform.screenSecurity.setBlockScreenshots(true)
    onDispose { app.platform.screenSecurity.setBlockScreenshots(app.repo.vault.value.settings.blockScreenshots) }
}

// "Criar de novo com este código" pede confirmação: o código pode ter vazado e a pessoa pode ter gerado outro em outro celular.
@Composable
internal fun RecreateDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) = Dialog(
    "Criar o cofre de novo?",
    onDismiss = onDismiss,
    actions = {
        Button("Cancelar", onDismiss, tone = ButtonTone.Ghost)
        Button("Criar de novo", onConfirm)
    },
) {
    BasicText(
        "O cofre deste código não existe mais na nuvem. Se você gerou um código novo em outro celular, use aquele: este pode ter vazado.",
        style = KlefkiType.md.copy(color = KlefkiColors.inkDim),
    )
}

// Conta um minuto por vez enquanto a tela está na composição: quem lê o valor recalcula "há N min" a cada minuto.
@Composable
internal fun rememberMinuteTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(MINUTE_MILLIS)
            tick++
        }
    }
    return tick
}

// Recado passageiro de uma tela da nuvem: 16dp das bordas, some em 3 s.
@Composable
internal fun Notice(text: String?, onGone: () -> Unit) {
    if (text == null) return
    LaunchedEffect(text) {
        delay(SNACKBAR_MILLIS)
        onGone()
    }
    Snackbar(text, Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s4))
}

// Pé de fluxo dos frames 6.12 e 6.13: a ação principal a 16dp das bordas, acima dos gestos.
@Composable
internal fun Footer(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().navigationBarsPadding().padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s4),
    verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
    content = content,
)

internal const val WORDS_WARNING_TITLE = "Cuidado com estas palavras"
internal const val WORDS_WARNING_BODY =
    "Quem tiver estas 12 palavras lê os seus códigos na nuvem e pode apagá-la. Guarde fora do celular e fora da nuvem das suas senhas."

// Salvar ou copiar as palavras pede um aviso antes, uma vez por tela.
@Composable
private fun WordsWarning(onConfirm: () -> Unit, onDismiss: () -> Unit) = Dialog(
    WORDS_WARNING_TITLE,
    onDismiss = onDismiss,
    actions = {
        Button("Cancelar", onDismiss, tone = ButtonTone.Ghost)
        Button("Entendi", onConfirm)
    },
) {
    BasicText(WORDS_WARNING_BODY, style = KlefkiType.md.copy(color = KlefkiColors.inkDim))
}

// As 12 palavras (frames 6.12 e 6.14): numeradas, 6 por coluna, "Copiar" (área de transferência sensível, limpa no prazo
// dos ajustes) e "Salvar arquivo" pelo mesmo seletor do backup. Enche o espaço que sobra; [bottom] fica embaixo.
@Composable
internal fun ColumnScope.RecoveryWords(app: AppState, words: List<String>, intro: String, bottom: @Composable ColumnScope.() -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var warned by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun warnThen(action: () -> Unit) = if (warned) action() else { pending = action }
    Column(
        Modifier
            .weight(1f)
            .verticalScroll(rememberScrollState())
            .padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
    ) {
        BasicText(intro, style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
        WordsGrid(words)
        Row(horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
            // compact: "Salvar arquivo" com o ícone só cabe em meia largura com 8dp de folga (o frame 6.12 tem 11dp).
            ButtonImpl(
                "Copiar",
                { warnThen { app.codes.copySecret(words.joinToString(" ")) } },
                Modifier.weight(1f),
                tone = ButtonTone.Secondary,
                state = ButtonState.Rest,
                width = ButtonWidth.Full,
                icon = IconName.Copy,
                ghostInk = false,
                compact = true,
            )
            ButtonImpl(
                if (saved) "Salvo" else "Salvar arquivo",
                { warnThen {
                    scope.launch {
                        try {
                            // O seletor de arquivos tira o app de vista: sem `external`, "Imediatamente" bloquearia na volta.
                            val done = app.external { app.platform.files.save(CODE_FILE, CODE_MIME, app.cloudUi.fileText(words).encodeToByteArray()) }
                            if (done) {
                                saved = true
                                notice = "Salvo como $CODE_FILE"
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            notice = SAVE_FAILED
                        }
                    }
                } },
                Modifier.weight(1f),
                tone = ButtonTone.Secondary,
                state = ButtonState.Rest,
                width = ButtonWidth.Full,
                icon = if (saved) IconName.Check else IconName.Download,
                ghostInk = false,
                compact = true,
            )
        }
    }
    Notice(notice) { notice = null }
    bottom()
    pending?.let { action ->
        WordsWarning(
            onConfirm = {
                warned = true
                pending = null
                action()
            },
            onDismiss = { pending = null },
        )
    }
}

@Composable
private fun WordsGrid(words: List<String>) {
    val shape = RoundedCornerShape(KlefkiShapes.control)
    val half = words.size / 2
    Row(
        Modifier
            .fillMaxWidth()
            .background(KlefkiColors.surface, shape)
            .border(1.dp, KlefkiColors.line, shape)
            .padding(vertical = KlefkiSpacing.s2),
    ) {
        listOf(0 to half, half to words.size).forEach { (from, to) ->
            Column(Modifier.weight(1f)) {
                for (i in from until to) {
                    Row(
                        Modifier.padding(horizontal = KlefkiSpacing.s3, vertical = KlefkiSpacing.s2),
                        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
                    ) {
                        BasicText(
                            "${i + 1}",
                            Modifier.width(22.dp).alignByBaseline(),
                            style = KlefkiType.xs.copy(color = KlefkiColors.inkFaint, textAlign = TextAlign.End),
                        )
                        BasicText(words[i], Modifier.alignByBaseline(), style = KlefkiType.md.copy(color = KlefkiColors.ink))
                    }
                }
            }
        }
    }
}
