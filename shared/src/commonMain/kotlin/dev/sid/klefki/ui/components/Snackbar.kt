package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.rememberEnter

// Recado passageiro: surface-2 com borda line. A posição (16dp das bordas, acima do FAB e dos gestos) e o
// tempo na tela são do chamador. Entra subindo 16dp com fade em 200 ms. Aviso que precisa ficar é Banner.
@Composable
fun Snackbar(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    val enter by rememberEnter(200)
    val shape = RoundedCornerShape(KlefkiShapes.card)
    Row(
        modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .graphicsLayer {
                alpha = enter
                translationY = 16.dp.toPx() * (1f - enter)
            }
            .background(KlefkiColors.surface2, shape)
            .border(1.dp, KlefkiColors.line, shape)
            .defaultMinSize(minHeight = KlefkiSpacing.touch)
            .padding(start = KlefkiSpacing.s4, end = if (actionLabel != null) KlefkiSpacing.s2 else KlefkiSpacing.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(text, Modifier.weight(1f).padding(vertical = KlefkiSpacing.s3), style = KlefkiType.sm.copy(color = KlefkiColors.ink))
        if (actionLabel != null) {
            Box(
                Modifier
                    .defaultMinSize(minHeight = KlefkiSpacing.touch)
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = KlefkiSpacing.s2),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(actionLabel, style = KlefkiType.sm.copy(color = KlefkiColors.accent, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}
