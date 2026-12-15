package dev.sid.klefki.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.brands.brandLogo
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiType

// Quadrado de 40dp: logo monocromático em tinta (22dp) quando o emissor tem um, senão a inicial em maiúscula.
@Composable
fun ServiceIcon(issuer: String, modifier: Modifier = Modifier) {
    val logo = remember(issuer) { brandLogo(issuer) }
    Box(
        modifier.size(40.dp).background(KlefkiColors.surface2, RoundedCornerShape(KlefkiShapes.control)),
        contentAlignment = Alignment.Center,
    ) {
        if (logo != null) {
            Image(
                logo,
                contentDescription = null,
                modifier = Modifier.size(22.dp).testTag("service-logo"),
                colorFilter = ColorFilter.tint(KlefkiColors.ink),
            )
        } else {
            BasicText(
                issuer.trim().take(1).uppercase().ifEmpty { "?" },
                style = KlefkiType.md.copy(color = KlefkiColors.inkDim, fontWeight = FontWeight.SemiBold, lineHeight = KlefkiType.md.fontSize),
            )
        }
    }
}
