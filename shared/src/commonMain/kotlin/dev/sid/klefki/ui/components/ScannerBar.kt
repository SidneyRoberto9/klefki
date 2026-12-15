package dev.sid.klefki.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType

// Barra do leitor de QR, 64dp, transparente por cima da câmera: voltar, título e lanterna, os dois botões
// preenchidos para se destacar do vídeo. A lanterna ligada vira tecla acesa (accent-soft).
@Composable
fun ScannerBar(
    title: String,
    torchOn: Boolean,
    onBack: () -> Unit,
    onTorch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(64.dp)
            .padding(horizontal = KlefkiSpacing.s1),
        horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(IconName.ArrowLeft, "Voltar", onBack, tone = IconButtonTone.Filled)
        BasicText(title, Modifier.weight(1f).padding(start = KlefkiSpacing.s1), style = KlefkiType.lg.copy(color = KlefkiColors.ink), maxLines = 1)
        IconButton(
            IconName.Flashlight,
            if (torchOn) "Desligar lanterna" else "Ligar lanterna",
            onTorch,
            tone = IconButtonTone.Filled,
            state = if (torchOn) IconButtonState.Selected else IconButtonState.Rest,
        )
    }
}
