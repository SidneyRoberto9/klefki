package dev.sid.klefki.ui.theme

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode

// Sem sobreposição cinza de toque/foco da foundation: o estado pressionado é desenhado por cada componente.
internal object NoIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {}
    override fun hashCode() = -1
    override fun equals(other: Any?) = other === this
}

val LocalContentColor = staticCompositionLocalOf { KlefkiColors.ink }

@Composable
fun KlefkiTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalKlefkiTypes provides rememberKlefkiTypes(),
        LocalContentColor provides KlefkiColors.ink,
        LocalIndication provides NoIndication,
        content = content,
    )
}
