package dev.sid.klefki.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion

private const val WARN_SECONDS = 5

// Trilho de 3dp que encolhe linear + "N s". Função pura de secondsLeft/period (sem relógio próprio): a cada
// tick o trilho pula para secondsLeft/period e desliza até (secondsLeft-1)/period em 1 s. Nos últimos 5 s
// trilho e número ficam warn, sem piscar, e o número vai a 600 (a cor sozinha não basta). Com "Remover
// animações" o trilho anda em degraus de 1 s.
@Composable
fun PeriodTimer(secondsLeft: Int, period: Int, modifier: Modifier = Modifier) {
    val warn = secondsLeft <= WARN_SECONDS
    val reduceMotion = LocalReduceMotion.current
    val fraction = remember { Animatable(fractionOf(secondsLeft, period)) }
    LaunchedEffect(secondsLeft, period, reduceMotion) {
        fraction.snapTo(fractionOf(secondsLeft, period))
        if (!reduceMotion && secondsLeft > 0) {
            fraction.animateTo(fractionOf(secondsLeft - 1, period), tween(1000, easing = LinearEasing))
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(16.dp)
            .clearAndSetSemantics {
                contentDescription = "$secondsLeft segundos restantes"
                text = AnnotatedString("$secondsLeft s")
            },
        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = if (warn) KlefkiColors.warn else KlefkiColors.inkDim
        Canvas(Modifier.weight(1f).height(3.dp)) {
            val radius = CornerRadius(KlefkiShapes.track.toPx())
            drawRoundRect(KlefkiColors.surface2, cornerRadius = radius)
            drawRoundRect(color, size = size.copy(width = size.width * fraction.value), cornerRadius = radius)
        }
        Box(Modifier.defaultMinSize(minWidth = 29.dp), contentAlignment = Alignment.CenterEnd) {
            BasicText(
                "$secondsLeft s",
                style = KlefkiType.xs.copy(color = color, fontWeight = if (warn) FontWeight.SemiBold else FontWeight.Normal),
                maxLines = 1,
            )
        }
    }
}

private fun fractionOf(seconds: Int, period: Int) = (seconds.toFloat() / period).coerceIn(0f, 1f)
