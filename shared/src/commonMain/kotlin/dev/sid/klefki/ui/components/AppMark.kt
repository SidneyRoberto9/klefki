package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.LocalContentColor

enum class AppMarkTone { Ink, Dim }

// Quadrado de 64dp com a marca do app; troque o slot icon por um KIcon quando a tela pede um pictograma.
@Composable
fun AppMark(
    modifier: Modifier = Modifier,
    tone: AppMarkTone = AppMarkTone.Ink,
    icon: @Composable () -> Unit = { BrandMark() },
) {
    val shape = RoundedCornerShape(KlefkiShapes.card)
    Box(
        modifier.size(64.dp).background(KlefkiColors.surface2, shape).border(1.dp, KlefkiColors.line, shape),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (tone == AppMarkTone.Dim) KlefkiColors.inkDim else KlefkiColors.ink) {
            icon()
        }
    }
}
