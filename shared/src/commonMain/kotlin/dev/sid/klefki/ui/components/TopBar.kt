package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType

// Barra do topo de 64dp (abaixo da barra de status, que ela pinta por baixo). Três formas:
// title (só título + actions), back (onBack + título) e search (onBack + o campo no lugar do título).
// scrolled = a lista rolou por baixo: fundo surface e linha embaixo.
@Composable
fun TopBar(
    title: String? = null,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    scrolled: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    search: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(if (scrolled) KlefkiColors.surface else KlefkiColors.ground)
            .drawBehind {
                if (scrolled) drawRect(KlefkiColors.line, topLeft = Offset(0f, size.height - 1.dp.toPx()), size = Size(size.width, 1.dp.toPx()))
            }
            .statusBarsPadding()
            .height(64.dp)
            .padding(start = if (onBack != null) KlefkiSpacing.s1 else KlefkiSpacing.s4, end = if (search != null) KlefkiSpacing.s4 else KlefkiSpacing.s1),
        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(IconName.ArrowLeft, "Voltar", onBack)
        if (search != null) {
            Box(Modifier.weight(1f)) { search() }
        } else {
            BasicText(
                title.orEmpty(),
                Modifier.weight(1f).semantics { heading() },
                style = KlefkiType.lg.copy(color = KlefkiColors.ink),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            actions()
        }
    }
}
