package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType

enum class BannerTone { Warn, Danger, Ok, Info }

// Aviso que fica, preso à tela. actionLabel + onAction = botão ghost no fim; onDismiss != null = x de 48dp
// (só em lembretes que podem esperar: bloqueio e relógio não são dispensáveis). icon troca o glifo do tom (aviso neutro com triângulo).
@Composable
fun Banner(
    text: String,
    modifier: Modifier = Modifier,
    tone: BannerTone = BannerTone.Warn,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    icon: IconName? = null,
) {
    val shape = RoundedCornerShape(KlefkiShapes.control)
    val color: Color = when (tone) {
        BannerTone.Warn -> KlefkiColors.warn
        BannerTone.Danger -> KlefkiColors.danger
        BannerTone.Ok -> KlefkiColors.ok
        BannerTone.Info -> KlefkiColors.inkDim
    }
    val borderColor = if (tone == BannerTone.Info) KlefkiColors.line else color
    val glyph = icon ?: when (tone) {
        BannerTone.Warn, BannerTone.Danger -> IconName.AlertTriangle
        BannerTone.Info -> IconName.Info
        BannerTone.Ok -> IconName.CircleCheck
    }
    val hasAction = actionLabel != null && onAction != null
    val dismissible = onDismiss != null
    val gap = if (dismissible) KlefkiSpacing.s2 else KlefkiSpacing.s3
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = KlefkiSpacing.touch)
            .background(KlefkiColors.surface, shape)
            .border(1.dp, borderColor, shape)
            .padding(start = KlefkiSpacing.s3, end = if (hasAction || dismissible) KlefkiSpacing.s1 else KlefkiSpacing.s3)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.align(Alignment.Top).padding(vertical = KlefkiSpacing.s3)) { KIcon(glyph, size = 20.dp, tint = color) }
        Spacer(Modifier.width(KlefkiSpacing.s3))
        BasicText(
            text,
            Modifier.weight(1f).padding(vertical = KlefkiSpacing.s3),
            style = KlefkiType.sm.copy(color = KlefkiColors.ink),
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.width(if (dismissible) KlefkiSpacing.s1 else gap))
            ButtonImpl(
                actionLabel, onAction, Modifier, ButtonTone.Ghost, ButtonState.Rest, ButtonWidth.Hug, null, ghostInk = true, compact = dismissible,
            )
        }
        if (dismissible) {
            Spacer(Modifier.width(gap))
            IconButton(IconName.X, "Dispensar aviso", onDismiss)
        }
    }
}
