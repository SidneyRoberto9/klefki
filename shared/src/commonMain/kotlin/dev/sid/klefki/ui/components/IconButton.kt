package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing

enum class IconButtonTone { Ghost, Filled }

enum class IconButtonState { Rest, Selected, Disabled }

// label vira o contentDescription: a ação em pt-BR ("Mostrar segredo"), não o desenho.
@Composable
fun IconButton(
    icon: IconName,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: IconButtonTone = IconButtonTone.Ghost,
    state: IconButtonState = IconButtonState.Rest,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val disabled = state == IconButtonState.Disabled
    val shape = RoundedCornerShape(KlefkiShapes.control)
    val filled = tone == IconButtonTone.Filled
    val background: Color
    val border: Color
    val content: Color
    when {
        disabled -> { background = Color.Transparent; border = if (filled) KlefkiColors.line else Color.Transparent; content = KlefkiColors.inkFaint }
        state == IconButtonState.Selected -> { background = KlefkiColors.accentSoft; border = KlefkiColors.accent; content = KlefkiColors.accent }
        filled && pressed -> { background = KlefkiColors.line; border = KlefkiColors.lineHover; content = KlefkiColors.ink }
        filled -> { background = KlefkiColors.surface2; border = KlefkiColors.line; content = KlefkiColors.ink }
        pressed -> { background = KlefkiColors.surface2; border = Color.Transparent; content = KlefkiColors.ink }
        else -> { background = Color.Transparent; border = Color.Transparent; content = KlefkiColors.inkDim }
    }
    Box(
        modifier
            .size(KlefkiSpacing.touch)
            .semantics { contentDescription = label; selected = state == IconButtonState.Selected }
            .clickable(source, indication = null, enabled = !disabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(background, shape)
                .then(if (disabled && filled) Modifier.dashedBorder(border, KlefkiShapes.control) else Modifier.border(1.dp, border, shape)),
            contentAlignment = Alignment.Center,
        ) {
            KIcon(icon, tint = content)
        }
    }
}
