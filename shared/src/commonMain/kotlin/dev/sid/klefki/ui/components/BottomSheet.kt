package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.rememberEnter

// Folha inferior modal, na árvore da tela (um Box que preenche o pai; ver Dialog). Sobe 250 ms ease-out sobre
// o véu; encosta na borda de baixo e pinta por baixo da barra de gestos, com o conteúdo acima dela. header
// substitui o título em texto (ícone + nome, como no menu de um grupo); title segue sendo o nome da folha no TalkBack.
// handleGap é o espaço entre a alça e o que vem abaixo. scrim = false deixa o que está por trás à vista e ao toque (o leitor de QR com o resultado em baixo); o Voltar ainda fecha. scrimHole: vão no véu (ver Scrim).
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun BottomSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    scrim: Boolean = true,
    scrimHole: Rect? = null,
    handleGap: Dp = KlefkiSpacing.s2,
    content: @Composable ColumnScope.() -> Unit,
) {
    val enter by rememberEnter(250)
    val outer = RoundedCornerShape(topStart = KlefkiShapes.card, topEnd = KlefkiShapes.card)
    val inner = RoundedCornerShape(topStart = KlefkiShapes.card - 1.dp, topEnd = KlefkiShapes.card - 1.dp)
    Box(modifier.fillMaxSize().modalRoot()) {
        if (scrim) Scrim(onDismiss, scrimHole) else BackHandler(onBack = onDismiss)
        // Fio de 1dp só em cima e nas laterais (sem linha na borda de baixo da tela): fundo line + miolo surface.
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .graphicsLayer { translationY = size.height * (1f - enter) }
                .background(KlefkiColors.line, outer)
                .modalPanel(title)
                .absorbTouches()
                .padding(start = 1.dp, end = 1.dp, top = 1.dp)
                .background(KlefkiColors.surface, inner)
                .navigationBarsPadding()
                .padding(bottom = KlefkiSpacing.s4),
        ) {
            Box(
                Modifier
                    .padding(top = KlefkiSpacing.s3, bottom = handleGap)
                    .align(Alignment.CenterHorizontally)
                    .size(32.dp, 4.dp)
                    .background(KlefkiColors.inkFaint, RoundedCornerShape(KlefkiShapes.track)),
            )
            if (header != null) {
                header()
            } else {
                BasicText(
                    title,
                    Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s3),
                    style = KlefkiType.lg.copy(color = KlefkiColors.ink),
                )
            }
            Column(content = content)
        }
    }
}
