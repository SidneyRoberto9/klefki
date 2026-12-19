package dev.sid.klefki.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion

enum class CodeState { Visible, Hidden, Copied }

private const val RENEW_MILLIS = 220
private const val RENEW_STAGGER_MILLIS = 20
private const val HIDDEN_SPOKEN = "Código oculto. Toque para mostrar."

// Agrupa 3+3 (6 dígitos), 4+3 e 4+4 (long, 7 e 8 dígitos, 28sp), 3+3+3 (9) ou 5+5 (10).
// Cada dígito é uma célula: quando o código muda,
// o antigo sobe e some e o novo entra de baixo, 220 ms, 20 ms de atraso por dígito. Não há estado de aviso:
// nos últimos 5 s os dígitos continuam tinta, só o PeriodTimer fica warn.
@Composable
fun CodeDigits(
    code: String,
    state: CodeState = CodeState.Visible,
    long: Boolean = code.length > 6,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val hidden = state == CodeState.Hidden
    val digits = if (hidden) "•".repeat(code.length) else code
    val groupSize = when (code.length) {
        9 -> 3
        10 -> 5
        else -> if (long) 4 else 3
    }
    val groups = digits.chunked(groupSize)
    val color by animateColorAsState(
        when (state) {
            CodeState.Hidden -> KlefkiColors.inkDim
            CodeState.Copied -> KlefkiColors.accent
            CodeState.Visible -> KlefkiColors.ink
        },
        tween(if (reduceMotion) 0 else 160),
    )
    val style = if (long) KlefkiType.codeLong else KlefkiType.code
    Row(
        modifier.clearAndSetSemantics {
            contentDescription = if (hidden) HIDDEN_SPOKEN else code.toList().joinToString(" ")
            text = AnnotatedString(groups.joinToString(" "))
        },
    ) {
        groups.forEachIndexed { g, group ->
            if (g > 0) Spacer(Modifier.width(KlefkiSpacing.s2))
            Row {
                group.forEachIndexed { i, char ->
                    Digit(char, g * groupSize + i, style, color, animate = !hidden && !reduceMotion)
                }
            }
        }
    }
}

@Composable
private fun Digit(char: Char, index: Int, style: TextStyle, color: Color, animate: Boolean) {
    if (!animate) {
        BasicText(char.toString(), style = style.copy(color = color))
        return
    }
    val delay = index * RENEW_STAGGER_MILLIS
    AnimatedContent(
        targetState = char,
        transitionSpec = {
            (slideInVertically(tween(RENEW_MILLIS, delay, EaseOut)) { it } + fadeIn(tween(RENEW_MILLIS, delay, EaseOut))) togetherWith
                (slideOutVertically(tween(RENEW_MILLIS, delay, EaseOut)) { -it } + fadeOut(tween(RENEW_MILLIS, delay, EaseOut)))
        },
        label = "digit",
    ) { shown ->
        BasicText(shown.toString(), style = style.copy(color = color))
    }
}
