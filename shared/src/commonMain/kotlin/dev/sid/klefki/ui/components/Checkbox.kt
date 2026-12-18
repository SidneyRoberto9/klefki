package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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

// onCheckedChange = null: só desenha (trailing de uma ListItem clicável).
@Composable
fun Checkbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(KlefkiShapes.track)
    val on = checked && enabled
    Box(
        modifier
            .size(width = 56.dp, height = KlefkiSpacing.touch)
            .then(
                if (onCheckedChange != null) {
                    Modifier.toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
                } else {
                    Modifier.semantics {
                        role = Role.Checkbox
                        toggleableState = ToggleableState(on)
                        if (!enabled) disabled()
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(20.dp)
                .background(if (on) KlefkiColors.accent else Color.Transparent, shape)
                .then(
                    when {
                        !enabled -> Modifier.dashedBorder(KlefkiColors.inkFaint, KlefkiShapes.track, 1.5.dp)
                        on -> Modifier.border(1.5.dp, KlefkiColors.accent, shape)
                        else -> Modifier.border(1.5.dp, KlefkiColors.controlBorder, shape)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (on) KIcon(IconName.Check, size = 16.dp, tint = KlefkiColors.onAccent)
        }
    }
}
