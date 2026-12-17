package dev.sid.klefki.ui.screens.cloud

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.accountsLabel
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// "Guardar na nuvem também?" (frame 6.18): depois de restaurar um arquivo, na lista, com a nuvem desligada. Qualquer
// resposta, inclusive fechar, vale como "agora não" e o app não pergunta de novo (fica nos ajustes do cofre).
@Composable
fun CloudAskDialog(app: AppState) {
    val accounts by app.cloudUi.askAfterRestore.collectAsState()
    val scope = rememberCoroutineScope()
    val count = accounts ?: return
    fun answered() {
        app.cloudUi.askAfterRestore.value = null
        scope.launch {
            try {
                app.repo.updateSettings { it.copy(cloudAskDismissed = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Só a marca não foi gravada: o app pergunta de novo na próxima restauração.
            }
        }
    }
    Dialog(
        "Guardar na nuvem também?",
        onDismiss = ::answered,
        actions = {
            Button("Tenho código", { answered(); app.push(Route.CloudRestore) }, tone = ButtonTone.Ghost)
            // Cloud primeiro na pilha: o fim da ativação volta a ela (e dali à lista).
            Button("Criar nuvem", { answered(); app.push(Route.Cloud); app.push(Route.CloudActivate) })
        },
    ) {
        BasicText(
            "O arquivo trouxe ${accountsLabel(count)}. Com a nuvem, um celular novo volta só com as 12 palavras, sem depender do arquivo.",
            style = KlefkiType.md.copy(color = KlefkiColors.inkDim),
        )
    }
}
