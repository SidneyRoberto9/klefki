package dev.sid.klefki.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

// "Remover animações" do Android: o shell fornece true e todo componente troca de estado sem animar.
val LocalReduceMotion = staticCompositionLocalOf { false }

// Progresso 0..1 de uma animação de entrada que roda uma vez ao compor (folha, diálogo, snackbar).
// Com "Remover animações" já nasce em 1: o componente aparece pronto.
@Composable
internal fun rememberEnter(durationMillis: Int): State<Float> {
    val reduceMotion = LocalReduceMotion.current
    val progress = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) progress.animateTo(1f, tween(durationMillis, easing = EaseOut))
    }
    return progress.asState()
}
