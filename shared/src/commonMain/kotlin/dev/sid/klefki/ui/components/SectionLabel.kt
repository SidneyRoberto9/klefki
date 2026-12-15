package dev.sid.klefki.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType

// Rótulo de seção em minúsculas ("contas", "segurança", "backup"), sem caixa alta nem tracking.
@Composable
fun SectionLabel(label: String, modifier: Modifier = Modifier) = BasicText(
    label,
    modifier
        .fillMaxWidth()
        .padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s5, bottom = KlefkiSpacing.s2)
        .semantics { heading() },
    style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
)
