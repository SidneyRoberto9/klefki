package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType

// 2 ou 3 opções lado a lado (Tipo, Dígitos, Período, Algoritmo); selected é o índice (base 0).
@Composable
fun SegmentedChoice(
    label: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(KlefkiShapes.control)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
        BasicText(label, style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clip(shape)
                .background(KlefkiColors.surface)
                .border(1.dp, KlefkiColors.controlBorder, shape)
                .padding(1.dp)
                .clip(RoundedCornerShape(KlefkiShapes.control - 1.dp))
                .selectableGroup(),
        ) {
            options.forEachIndexed { index, text ->
                val active = index == selected
                val divider = index > 0 && !active && index - 1 != selected
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = KlefkiSpacing.touch)
                        .background(if (active) KlefkiColors.accentSoft else KlefkiColors.surface)
                        .then(if (active) Modifier.border(1.dp, KlefkiColors.accent, RectangleShape) else Modifier)
                        .drawBehind {
                            if (divider) {
                                drawLine(KlefkiColors.line, Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx())
                            }
                        }
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(index) })
                        .padding(horizontal = KlefkiSpacing.s2, vertical = KlefkiSpacing.s2),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text,
                        style = KlefkiType.md.copy(
                            color = if (active) KlefkiColors.accent else KlefkiColors.inkDim,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                        ),
                        maxLines = 2,
                    )
                }
            }
        }
    }
}
