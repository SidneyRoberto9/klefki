package dev.sid.klefki.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType

// Desenho do próprio produto: cartão com o código vazio e o trilho do período (viewBox 120x80 do Doop).
@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = KlefkiSpacing.s5, vertical = KlefkiSpacing.s6),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
    ) {
        Canvas(Modifier.padding(bottom = KlefkiSpacing.s3).size(width = 120.dp, height = 80.dp)) {
            val unit = size.width / 120f
            fun line(x1: Float, x2: Float, y: Float, color: androidx.compose.ui.graphics.Color) = drawLine(
                color, Offset(x1 * unit, y * unit), Offset(x2 * unit, y * unit), strokeWidth = 3 * unit, cap = StrokeCap.Round,
            )
            drawRoundRect(
                KlefkiColors.lineHover,
                topLeft = Offset(1 * unit, 1 * unit),
                size = Size(118 * unit, 56 * unit),
                cornerRadius = CornerRadius(12 * unit),
                style = Stroke(2 * unit),
            )
            listOf(18f, 32f, 46f, 66f, 80f, 94f).forEach { line(it, it + 8, 29f, KlefkiColors.inkFaint) }
            line(18f, 102f, 72f, KlefkiColors.surface2)
            line(18f, 48f, 72f, KlefkiColors.inkDim)
        }
        BasicText(
            title,
            Modifier.semantics { heading() },
            style = KlefkiType.lg.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
        )
        BasicText(
            body,
            Modifier.widthIn(max = 300.dp),
            style = KlefkiType.md.copy(color = KlefkiColors.inkDim, textAlign = TextAlign.Center),
        )
        if (action != null) Column(Modifier.padding(top = KlefkiSpacing.s3)) { action() }
    }
}
