package dev.sid.klefki.ui.screens.backup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlin.math.roundToInt

/** "3,1 KB", "184 KB", "812 B": o tamanho como os frames 6.4 e 6.5 mostram. */
internal fun formatSize(bytes: Int): String {
    if (bytes < 1_024) return "$bytes B"
    val kb = bytes / 1_024.0
    if (kb >= 1_024) return "${tenths(kb / 1_024)} MB"
    return if (kb >= 100) "${kb.roundToInt()} KB" else "${tenths(kb)} KB"
}

private fun tenths(value: Double): String {
    val t = (value * 10).roundToInt()
    return "${t / 10},${t % 10}"
}

// Cartão de pares "Arquivo · klefki-….totp" dos resultados de exportar e importar: rótulo ink-dim à esquerda, valor à direita.
@Composable
internal fun KeyValueCard(rows: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(KlefkiShapes.card)
    Column(
        modifier
            .fillMaxWidth()
            .background(KlefkiColors.surface, shape)
            .border(1.dp, KlefkiColors.line, shape)
            .padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s1),
    ) {
        rows.forEachIndexed { i, (key, value) ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(KlefkiColors.line))
            Row(
                Modifier.fillMaxWidth().padding(vertical = KlefkiSpacing.s3),
                horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
            ) {
                BasicText(key, style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
                BasicText(value, Modifier.weight(1f), style = KlefkiType.sm.copy(color = KlefkiColors.ink, textAlign = TextAlign.End))
            }
        }
    }
}
