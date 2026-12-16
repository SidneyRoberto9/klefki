package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalContentColor

enum class ListItemTone { Neutral, Danger }

enum class ListItemState { Rest, Disabled }

enum class ListItemEmphasis { Normal, Strong }

enum class ListItemLines { Two, One }

// A linha inteira é o alvo de toque. icon e trailing são slots; o trailing tem pelo menos 48dp e termina
// no mesmo x para valor em texto (ListItemValue), chevron e Switch. Sem supporting a linha é de uma só (56dp).
@Composable
fun ListItem(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    onClick: (() -> Unit)? = null,
    tone: ListItemTone = ListItemTone.Neutral,
    state: ListItemState = ListItemState.Rest,
    emphasis: ListItemEmphasis = ListItemEmphasis.Normal,
    lines: ListItemLines = if (supporting.isNullOrEmpty()) ListItemLines.One else ListItemLines.Two,
    supportingMaxLines: Int = 2,
    titleMaxLines: Int = 1,
    supportingOverflow: TextOverflow = TextOverflow.Ellipsis,
    icon: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val disabled = state == ListItemState.Disabled
    val titleColor = when {
        disabled -> KlefkiColors.inkFaint
        tone == ListItemTone.Danger -> KlefkiColors.danger
        else -> KlefkiColors.ink
    }
    val iconColor = when {
        disabled -> KlefkiColors.inkFaint
        tone == ListItemTone.Danger -> KlefkiColors.danger
        else -> KlefkiColors.inkDim
    }
    val trailingColor = if (disabled) KlefkiColors.inkFaint else KlefkiColors.inkDim
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = if (lines == ListItemLines.Two) 72.dp else 56.dp)
            .background(if (pressed && !disabled && onClick != null) KlefkiColors.surface2 else Color.Transparent)
            .then(
                if (onClick != null) {
                    Modifier.clickable(source, indication = null, enabled = !disabled, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s2, top = KlefkiSpacing.s1, bottom = KlefkiSpacing.s1),
        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            CompositionLocalProvider(LocalContentColor provides iconColor) { icon() }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                title,
                style = KlefkiType.md.copy(
                    color = titleColor,
                    fontWeight = if (emphasis == ListItemEmphasis.Strong) FontWeight.SemiBold else FontWeight.Normal,
                ),
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (lines == ListItemLines.Two && !supporting.isNullOrEmpty()) {
                BasicText(
                    supporting,
                    style = KlefkiType.sm.copy(color = if (disabled) KlefkiColors.inkFaint else KlefkiColors.inkDim),
                    maxLines = supportingMaxLines,
                    overflow = supportingOverflow,
                )
            }
        }
        if (trailing != null) {
            Box(Modifier.defaultMinSize(KlefkiSpacing.touch, KlefkiSpacing.touch), contentAlignment = Alignment.CenterEnd) {
                CompositionLocalProvider(LocalContentColor provides trailingColor) { trailing() }
            }
        }
    }
}

// Valor em texto no trailing ("30 s", "1.0.0"): sm ink-dim (ou [color], ex. ok e warn da sincronia do relógio), 8dp antes da borda do trailing.
@Composable
fun ListItemValue(text: String, color: Color = LocalContentColor.current) = BasicText(
    text,
    Modifier.padding(end = KlefkiSpacing.s2),
    style = KlefkiType.sm.copy(color = color),
    maxLines = 1,
)

// O ícone ocupa 40dp centrado, para o texto alinhar com o do cabeçalho (logo de 40dp); as folhas de ações usam o mesmo.
@Composable
internal fun Slot(icon: @Composable () -> Unit) = Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) { icon() }
