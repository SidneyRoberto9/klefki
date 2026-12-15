package dev.sid.klefki.ui.screens.add

import androidx.compose.runtime.Composable
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.BottomSheet
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem

// "Adicionar conta" (frame 3.1): a folha com as três portas de entrada, sobre a lista. Cada escolha troca a folha
// pela tela de destino, então o Voltar dela já cai na lista. Compor depois da lista quando a rota do topo é AddChoice.
@Composable
fun AddChoiceSheet(app: AppState) {
    BottomSheet("Adicionar conta", onDismiss = { app.pop() }) {
        Choice("Ler QR", "Aponte a câmera para o QR", IconName.Scan) { app.replace(Route.ScanQr) }
        Choice("Digitar chave", "Cole ou digite o segredo Base32", IconName.Keyboard) { app.replace(Route.EnterKey) }
        Choice("Importar backup", ".totp, .json ou otpauth://", IconName.FileUp) { app.replace(Route.Import) }
    }
}

@Composable
private fun Choice(title: String, supporting: String, icon: IconName, onClick: () -> Unit) = ListItem(
    title,
    supporting = supporting,
    onClick = onClick,
    icon = { KIcon(icon) },
    trailing = { KIcon(IconName.ChevronRight) },
)
