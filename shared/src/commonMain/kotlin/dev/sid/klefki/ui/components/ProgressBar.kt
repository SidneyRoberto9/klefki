package dev.sid.klefki.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.LocalReduceMotion

// Sem warn: amarelo é só de código expirando e relógio fora de sincronia.
enum class ProgressTone { Accent, Ok, Neutral, Danger }

private const val INDETERMINATE_FRACTION = 0.35f

// progress = null: indeterminada (sem contagem). Não é o contador do TOTP (PeriodTimer).
@Composable
fun ProgressBar(progress: Float?, modifier: Modifier = Modifier, tone: ProgressTone = ProgressTone.Accent) {
    val color = when (tone) {
        ProgressTone.Accent -> KlefkiColors.accent
        ProgressTone.Ok -> KlefkiColors.ok
        ProgressTone.Neutral -> KlefkiColors.inkDim
        ProgressTone.Danger -> KlefkiColors.danger
    }
    val reduceMotion = LocalReduceMotion.current
    val shown by animateFloatAsState(progress?.coerceIn(0f, 1f) ?: 0f, if (reduceMotion) tween(0) else tween(200))
    val slide = if (progress != null || reduceMotion) {
        0f
    } else {
        val transition = rememberInfiniteTransition()
        val animated by transition.animateFloat(
            -1f, 2.9f,
            infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        )
        animated
    }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .semantics {
                if (progress != null) progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
            },
    ) {
        val radius = CornerRadius(KlefkiShapes.track.toPx())
        drawRoundRect(KlefkiColors.surface2, size = size, cornerRadius = radius)
        if (progress != null) {
            drawFill(color, 0f, size.width * shown, radius)
        } else {
            val barWidth = size.width * INDETERMINATE_FRACTION
            val left = if (reduceMotion) size.width * 0.32f else slide * barWidth
            drawFill(color, left, barWidth, radius)
        }
    }
}

private fun DrawScope.drawFill(color: Color, left: Float, width: Float, radius: CornerRadius) {
    val start = left.coerceAtLeast(0f)
    val end = (left + width).coerceAtMost(size.width)
    if (end > start) drawRoundRect(color, Offset(start, 0f), Size(end - start, size.height), radius)
}
