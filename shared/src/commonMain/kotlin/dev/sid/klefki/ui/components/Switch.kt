package dev.sid.klefki.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.LocalReduceMotion

// onCheckedChange = null: só desenha (o trailing de uma ListItem), a linha inteira é o alvo de toque.
// Desabilitada, a chave sempre aparece desligada (preferência indisponível), como no Doop.
@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val on = checked && enabled
    val shape = RoundedCornerShape(KlefkiShapes.control)
    val travel by animateDpAsState(if (on) 20.dp else 0.dp, if (LocalReduceMotion.current) tween(0) else tween(160))
    val trackColor = if (on) KlefkiColors.accent else KlefkiColors.surface2
    val trackBorder = if (on) KlefkiColors.accent else KlefkiColors.controlBorder
    val knobColor = when {
        !enabled -> KlefkiColors.inkFaint
        on -> KlefkiColors.onAccent
        else -> KlefkiColors.inkDim
    }
    Box(
        modifier
            .size(width = 56.dp, height = KlefkiSpacing.touch)
            .then(
                if (onCheckedChange != null) {
                    Modifier.toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                } else {
                    Modifier.semantics {
                        role = Role.Switch
                        toggleableState = ToggleableState(on)
                        if (!enabled) disabled()
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = 44.dp, height = KlefkiSpacing.s5)
                .background(if (enabled) trackColor else Color.Transparent, shape)
                .then(
                    if (enabled) Modifier.border(1.dp, trackBorder, shape)
                    else Modifier.dashedBorder(KlefkiColors.line, KlefkiShapes.control),
                ),
        ) {
            Box(
                Modifier
                    .offset(x = 3.dp + travel, y = 3.dp)
                    .size(16.dp)
                    .background(knobColor, RoundedCornerShape(4.dp)),
            )
        }
    }
}
