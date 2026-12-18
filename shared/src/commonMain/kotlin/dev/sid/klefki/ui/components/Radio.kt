package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing

// onClick = null: só desenha (trailing de uma ListItem clicável).
@Composable
fun Radio(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(width = 56.dp, height = KlefkiSpacing.touch)
            .then(
                if (onClick != null) {
                    Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick)
                } else {
                    Modifier.semantics {
                        role = Role.RadioButton
                        this.selected = selected
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(20.dp).border(1.5.dp, if (selected) KlefkiColors.accent else KlefkiColors.controlBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(11.dp).background(KlefkiColors.accent, CircleShape))
        }
    }
}
