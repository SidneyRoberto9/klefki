package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.rememberEnter

// Véu atrás de diálogo e folha: cobre o pai (a tela), entra em fade de 200 ms e dispensa ao toque ou ao Voltar.
// Por ser um alvo de toque que preenche a tela, o Compose o trata como barreira de interação e tira do
// TalkBack o conteúdo que fica por baixo dele.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Scrim(onDismiss: () -> Unit) {
    val enter by rememberEnter(200)
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .testTag("scrim")
            .fillMaxSize()
            .graphicsLayer { alpha = enter }
            .background(KlefkiColors.scrim)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Fechar", role = Role.Button, onClick = onDismiss),
    )
}

// Raiz do overlay: o foco do teclado não sai dele (Tab e setas ficam no véu e no painel).
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.modalRoot(): Modifier = focusProperties { exit = { FocusRequester.Cancel } }.focusGroup()

// Painel do overlay: o título é o nome do painel para o TalkBack, e o grupo é lido de uma vez.
internal fun Modifier.modalPanel(title: String): Modifier = semantics {
    paneTitle = title
    isTraversalGroup = true
}

// Absorve o toque no corpo do diálogo/folha para ele não chegar ao véu por baixo.
internal fun Modifier.absorbTouches(): Modifier = pointerInput(Unit) { detectTapGestures { } }

// Confirmação modal, desenhada dentro da árvore da tela (um Box que preenche o pai), não numa janela
// à parte: assim herda FLAG_SECURE. Título em pergunta, corpo em body, ações à direita (cancelar
// primeiro, a principal por último). Entra com fade + escala 0.96 → 1 em 180 ms.
@Composable
fun Dialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    val enter by rememberEnter(180)
    val shape = RoundedCornerShape(KlefkiShapes.card)
    Box(modifier.fillMaxSize().modalRoot(), contentAlignment = Alignment.Center) {
        Scrim(onDismiss)
        Column(
            Modifier
                .padding(horizontal = KlefkiSpacing.s5)
                .widthIn(max = 342.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = enter
                    scaleX = 0.96f + 0.04f * enter
                    scaleY = 0.96f + 0.04f * enter
                }
                .background(KlefkiColors.surface, shape)
                .border(1.dp, KlefkiColors.line, shape)
                .modalPanel(title)
                .absorbTouches()
                .padding(start = KlefkiSpacing.s5, end = KlefkiSpacing.s5, top = KlefkiSpacing.s5, bottom = KlefkiSpacing.s4),
            verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
        ) {
            BasicText(title, style = KlefkiType.lg.copy(color = KlefkiColors.ink))
            Column(verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3), content = body)
            // Os 8dp que o botão ghost tem de folga ficam do lado de fora do corpo (offset); sem a largura livre
            // o último botão seria espremido por esses 8dp e cortaria o rótulo.
            Row(
                Modifier.fillMaxWidth().wrapContentWidth(Alignment.End, unbounded = true).offset(x = KlefkiSpacing.s2),
                horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}
