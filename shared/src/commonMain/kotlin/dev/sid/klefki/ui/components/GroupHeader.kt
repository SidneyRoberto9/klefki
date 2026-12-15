package dev.sid.klefki.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sid.klefki.model.Group
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion

// Linha de 56dp inteira é o botão: toque abre/fecha, toque longo abre as ações do grupo. singleIssuer != null
// = todas as contas são do mesmo serviço (logo dele); null = serviços misturados (pasta). matched != null na
// busca: "3 de 5". O chevron gira 180° em 200 ms.
@Composable
fun GroupHeader(
    group: Group,
    count: Int,
    singleIssuer: String?,
    onToggle: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    matched: Int? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduceMotion = LocalReduceMotion.current
    val background by animateColorAsState(
        when {
            pressed -> KlefkiColors.surface2
            group.expanded -> KlefkiColors.surface
            else -> KlefkiColors.ground
        },
        tween(if (reduceMotion) 0 else 160),
    )
    val rotation by animateFloatAsState(if (group.expanded) 180f else 0f, tween(if (reduceMotion) 0 else 200, easing = EaseOut))
    val countText = when {
        matched != null -> "$matched de $count"
        count == 1 -> "1 conta"
        else -> "$count contas"
    }
    Row(
        modifier
            .testTag("group-header")
            .fillMaxWidth()
            .height(56.dp)
            .background(background)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClickLabel = if (group.expanded) "Recolher grupo" else "Expandir grupo",
                onLongClickLabel = "Abrir ações do grupo",
                onClick = onToggle,
                onLongClick = onMenu,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "${group.name}, grupo, $countText"
                stateDescription = if (group.expanded) "expandido" else "recolhido"
            }
            .padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s1),
        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (singleIssuer != null) {
            ServiceIcon(singleIssuer)
        } else {
            Box(
                Modifier.size(40.dp).background(KlefkiColors.surface2, RoundedCornerShape(KlefkiShapes.control)),
                contentAlignment = Alignment.Center,
            ) {
                KIcon(IconName.Folder, size = 20.dp, tint = KlefkiColors.inkDim)
            }
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                group.name,
                Modifier.weight(1f, fill = false),
                style = KlefkiType.md.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(countText, style = KlefkiType.sm.copy(color = KlefkiColors.inkDim), maxLines = 1)
        }
        Box(Modifier.size(KlefkiSpacing.touch).graphicsLayer { rotationZ = rotation }, contentAlignment = Alignment.Center) {
            KIcon(IconName.ChevronDown, tint = KlefkiColors.inkDim)
        }
    }
}
