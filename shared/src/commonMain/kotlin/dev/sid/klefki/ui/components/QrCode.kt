package dev.sid.klefki.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import io.github.alexzhirkevich.qrose.options.QrBrush
import io.github.alexzhirkevich.qrose.options.QrErrorCorrectionLevel
import io.github.alexzhirkevich.qrose.options.solid
import io.github.alexzhirkevich.qrose.rememberQrCodePainter

// QR de uma conta (data = URI otpauth://): cartão claro de 240dp, módulos em ground sobre fundo tinta, para o
// leitor de outro app ler com contraste máximo. É a única superfície clara do app, de propósito. Correção M.
// A descrição não leva o conteúdo: o segredo não vai para o leitor de tela.
@Composable
fun QrCode(data: String, modifier: Modifier = Modifier) {
    val painter = rememberQrCodePainter(data) {
        colors {
            dark = QrBrush.solid(KlefkiColors.ground)
            light = QrBrush.solid(KlefkiColors.ink)
        }
        errorCorrectionLevel = QrErrorCorrectionLevel.Medium
    }
    Box(
        modifier
            .size(240.dp)
            .background(KlefkiColors.ink, RoundedCornerShape(KlefkiShapes.card))
            .padding(16.dp)
            .semantics { contentDescription = "Código QR da conta" },
    ) {
        Image(painter, contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}
