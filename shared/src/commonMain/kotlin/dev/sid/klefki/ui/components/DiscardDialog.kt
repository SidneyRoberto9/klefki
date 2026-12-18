package dev.sid.klefki.ui.components

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiType

// Voltar com o formulário alterado: confirma antes de jogar fora o que foi digitado.
@Composable
fun DiscardDialog(onKeep: () -> Unit, onDiscard: () -> Unit) {
    Dialog(
        "Descartar o que digitou?",
        onDismiss = onKeep,
        actions = {
            Button("Continuar editando", onKeep, tone = ButtonTone.Ghost)
            Button("Descartar", onDiscard, tone = ButtonTone.Danger)
        },
    ) {
        BasicText("As alterações ainda não foram salvas e serão perdidas.", style = KlefkiType.md.copy(color = KlefkiColors.inkDim))
    }
}
