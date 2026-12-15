package dev.sid.klefki.ui.components

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion

// Ação principal da lista: "+ Adicionar" accent de 56dp; expanded = false recolhe só no ícone (lista rolada),
// com a largura animando em 160 ms. A margem de 16dp das bordas e dos gestos é do chamador.
@Composable
fun Fab(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
    contentDescription: String = label,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(KlefkiShapes.card)
    Row(
        modifier
            .then(if (LocalReduceMotion.current) Modifier else Modifier.animateContentSize(tween(160, easing = EaseOut)))
            .shadow(6.dp, shape, ambientColor = KlefkiColors.scrim, spotColor = KlefkiColors.scrim)
            .height(56.dp)
            .defaultMinSize(minWidth = 56.dp)
            .background(if (pressed) KlefkiColors.accentHover else KlefkiColors.accent, shape)
            .semantics { this.contentDescription = contentDescription }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .padding(start = if (expanded) KlefkiSpacing.s4 else 0.dp, end = if (expanded) KlefkiSpacing.s5 else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KIcon(IconName.Plus, tint = KlefkiColors.onAccent)
        if (expanded) {
            BasicText(
                label,
                style = KlefkiType.md.copy(color = KlefkiColors.onAccent, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        }
    }
}
