package dev.sid.klefki.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion

enum class ButtonTone { Primary, Secondary, Ghost, Danger }

enum class ButtonState { Rest, Disabled, Loading }

enum class ButtonWidth { Hug, Full }

@Composable
fun Button(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: ButtonTone = ButtonTone.Primary,
    state: ButtonState = ButtonState.Rest,
    width: ButtonWidth = ButtonWidth.Hug,
    icon: IconName? = null,
) = ButtonImpl(label, onClick, modifier, tone, state, width, icon, ghostInk = false)

// ghostInk: o Banner pinta o texto da ação em tinta, não em ink-dim. compact: com o x do Banner ao lado a ação
// perde folga (8dp de cada lado, sem largura mínima), como no Doop.
@Composable
internal fun ButtonImpl(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    tone: ButtonTone,
    state: ButtonState,
    width: ButtonWidth,
    icon: IconName?,
    ghostInk: Boolean,
    compact: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val disabled = state == ButtonState.Disabled
    val colors = buttonColors(tone, disabled, pressed, ghostInk)
    val shape = RoundedCornerShape(KlefkiShapes.control)
    Row(
        modifier
            .then(if (width == ButtonWidth.Full) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = KlefkiSpacing.touch)
            .defaultMinSize(minWidth = if (compact) 0.dp else KlefkiSpacing.touch)
            .background(colors.background, shape)
            .border(1.dp, colors.border, shape)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = state == ButtonState.Rest,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(vertical = KlefkiSpacing.s2)
            .padding(horizontal = if (compact) KlefkiSpacing.s2 else if (tone == ButtonTone.Ghost) KlefkiSpacing.s4 else KlefkiSpacing.s5),
        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state == ButtonState.Loading) {
            Spinner(colors.content)
        } else if (icon != null) {
            KIcon(icon, size = 20.dp, tint = colors.content)
        }
        BasicText(label, style = KlefkiType.md.copy(color = colors.content, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center), maxLines = 2)
    }
}

private class ButtonColors(val background: Color, val border: Color, val content: Color)

private fun buttonColors(tone: ButtonTone, disabled: Boolean, pressed: Boolean, ghostInk: Boolean): ButtonColors {
    if (disabled) {
        return if (tone == ButtonTone.Ghost) {
            ButtonColors(Color.Transparent, Color.Transparent, KlefkiColors.inkFaint)
        } else {
            ButtonColors(KlefkiColors.surface2, KlefkiColors.surface2, KlefkiColors.inkFaint)
        }
    }
    return when (tone) {
        ButtonTone.Primary -> {
            val fill = if (pressed) KlefkiColors.accentHover else KlefkiColors.accent
            ButtonColors(fill, fill, KlefkiColors.onAccent)
        }
        ButtonTone.Secondary ->
            if (pressed) {
                ButtonColors(KlefkiColors.line, KlefkiColors.lineHover, KlefkiColors.ink)
            } else {
                ButtonColors(KlefkiColors.surface2, KlefkiColors.line, KlefkiColors.ink)
            }
        ButtonTone.Ghost -> {
            val rest = if (ghostInk) KlefkiColors.ink else KlefkiColors.inkDim
            if (pressed) {
                ButtonColors(KlefkiColors.surface2, Color.Transparent, KlefkiColors.ink)
            } else {
                ButtonColors(Color.Transparent, Color.Transparent, rest)
            }
        }
        ButtonTone.Danger -> {
            val fill = if (pressed) lerp(KlefkiColors.danger, Color.White, 0.12f) else KlefkiColors.danger
            ButtonColors(fill, fill, KlefkiColors.onAccent)
        }
    }
}

@Composable
private fun Spinner(color: Color) {
    val angle = if (LocalReduceMotion.current) {
        0f
    } else {
        val transition = rememberInfiniteTransition()
        val animated by transition.animateFloat(
            0f, 360f,
            infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Restart),
        )
        animated
    }
    Canvas(Modifier.size(18.dp)) {
        val stroke = 2.dp.toPx()
        rotate(angle) {
            drawArc(
                color = color,
                startAngle = 45f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(stroke, cap = StrokeCap.Butt),
            )
        }
    }
}
