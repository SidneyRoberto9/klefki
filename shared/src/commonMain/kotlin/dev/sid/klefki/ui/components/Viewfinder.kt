package dev.sid.klefki.ui.components

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion

enum class ViewfinderState { Searching, Detected, Invalid, Off }

private val FRAME = 256.dp
private val SNAPPED = 232.dp
private val MARK_LENGTH = 36.dp
private val MARK_STROKE = 4.dp

// Camada do leitor de QR por cima da câmera (que o chamador põe por baixo): escurece tudo menos um recorte
// quadrado de 256dp (12dp de raio), com marcas de canto de 4dp. Searching: marcas tinta; Detected: o recorte
// encaixa em 232dp em 180 ms e as marcas ficam accent; Invalid: encaixa e fica danger (QR que não é de conta
// 2FA); Off: só preto, câmera sem permissão ou ainda fechada. hint (vazio some) aparece 24dp sob o recorte.
@Composable
fun Viewfinder(state: ViewfinderState, hint: String, modifier: Modifier = Modifier) {
    val description = Modifier.semantics { contentDescription = "Imagem da câmera" }
    if (state == ViewfinderState.Off) {
        Box(modifier.fillMaxSize().background(KlefkiColors.camera).then(description))
        return
    }
    val reduceMotion = LocalReduceMotion.current
    val side by animateDpAsState(
        if (state == ViewfinderState.Searching) FRAME else SNAPPED,
        tween(if (reduceMotion) 0 else 180, easing = EaseOut),
    )
    val mark = when (state) {
        ViewfinderState.Detected -> KlefkiColors.accent
        ViewfinderState.Invalid -> KlefkiColors.danger
        else -> KlefkiColors.ink
    }
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds().then(description)) {
        val centerY = maxHeight * CENTER_Y
        Canvas(Modifier.fillMaxSize()) {
            val half = side.toPx() / 2
            val frame = Rect(Offset(size.width / 2 - half, centerY.toPx() - half), Size(half * 2, half * 2))
            val radius = KlefkiShapes.card.toPx()
            val cutout = Path().apply { addRoundRect(RoundRect(frame, CornerRadius(radius))) }
            clipPath(cutout, ClipOp.Difference) { drawRect(KlefkiColors.ground.copy(alpha = 0.5f)) }
            drawMarks(frame, radius, mark)
        }
        if (hint.isNotEmpty()) {
            BasicText(
                hint,
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = viewfinderHintTop(maxHeight))
                    .widthIn(max = 326.dp)
                    .background(KlefkiColors.ground.copy(alpha = 0.8f), RoundedCornerShape(KlefkiShapes.control))
                    .padding(horizontal = KlefkiSpacing.s3, vertical = KlefkiSpacing.s2),
                style = KlefkiType.sm.copy(color = KlefkiColors.ink, textAlign = TextAlign.Center),
            )
        }
    }
}

private const val CENTER_Y = 328f / 796f

/** Onde começa o aviso sob o recorte de 256dp numa tela de altura [height]; a dica e o aviso de QR inválido partem daqui. */
internal fun viewfinderHintTop(height: Dp): Dp = height * CENTER_Y + FRAME / 2 + KlefkiSpacing.s5

private fun DrawScope.drawMarks(frame: Rect, radius: Float, color: Color) {
    val stroke = MARK_STROKE.toPx()
    val length = MARK_LENGTH.toPx()
    val inset = stroke / 2
    val left = frame.left + inset
    val top = frame.top + inset
    val right = frame.right - inset
    val bottom = frame.bottom - inset
    val r = radius - inset
    val d = r * 2
    val marks = Path().apply {
        moveTo(left, top + length); lineTo(left, top + r); arcTo(Rect(left, top, left + d, top + d), 180f, 90f, false); lineTo(left + length, top)
        moveTo(right - length, top); lineTo(right - r, top); arcTo(Rect(right - d, top, right, top + d), 270f, 90f, false); lineTo(right, top + length)
        moveTo(right, bottom - length); lineTo(right, bottom - r); arcTo(Rect(right - d, bottom - d, right, bottom), 0f, 90f, false); lineTo(right - length, bottom)
        moveTo(left + length, bottom); lineTo(left + r, bottom); arcTo(Rect(left, bottom - d, left + d, bottom), 90f, 90f, false); lineTo(left, bottom - length)
    }
    drawPath(marks, color, style = Stroke(stroke, cap = StrokeCap.Butt))
}
