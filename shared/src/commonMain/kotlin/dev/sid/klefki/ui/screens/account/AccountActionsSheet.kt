package dev.sid.klefki.ui.screens.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.params
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.BottomSheet
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ListItemEmphasis
import dev.sid.klefki.ui.components.ListItemState
import dev.sid.klefki.ui.components.ListItemTone
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.Slot
import dev.sid.klefki.ui.components.accountRowTexts
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.components.accountsLabel
import kotlinx.coroutines.launch

private enum class Mode { Menu, MoveToGroup, Delete }

private const val DELETE_FAILED = "Não foi possível excluir a conta."

// Menu da conta (frame 4.1) e o que ele abre sem trocar de tela: escolher o grupo e a confirmação de excluir (4.5).
// Compor dentro de um container de tela cheia, depois da lista, quando a rota do topo é AccountActions(id).
@Composable
fun AccountActionsSheet(id: String, app: AppState) {
    val vault by app.repo.vault.collectAsState()
    val account = vault.accounts.firstOrNull { it.id == id }
    var mode by remember { mutableStateOf(Mode.Menu) }
    val scope = rememberCoroutineScope()
    val close = { app.pop(); Unit }
    // Sai só se esta ainda é a rota do topo: a conta que some (excluir) dispara o LaunchedEffect abaixo e o
    // popTo explícito do mesmo gesto; sem a guarda os dois desempilhariam.
    LaunchedEffect(account == null) {
        if (account == null && app.route.value == Route.AccountActions(id)) app.pop()
    }
    if (account == null) return
    when (mode) {
        Mode.Menu -> Menu(account, app, onMoveToGroup = { mode = Mode.MoveToGroup }, onDelete = { mode = Mode.Delete })
        Mode.MoveToGroup -> BottomSheet("Mover para grupo", onDismiss = close) {
            val groups = vault.groups
            groups.forEach { group ->
                val count = vault.accounts.count { it.groupId == group.id }
                ListItem(
                    group.name,
                    supporting = accountsLabel(count),
                    onClick = {
                        scope.launch {
                            if (account.groupId != group.id) moveToGroup(app, id, group.id)
                            close()
                        }
                    },
                    icon = { Slot { KIcon(IconName.Folder) } },
                    trailing = if (account.groupId == group.id) ({ KIcon(IconName.Check) }) else null,
                )
            }
            if (account.groupId != null) {
                ListItem("Sem grupo", onClick = { scope.launch { moveToGroup(app, id, null); close() } }, icon = { Slot { KIcon(IconName.Ungroup) } })
            }
            ListItem("Novo grupo", onClick = { app.replace(Route.CreateGroup(null, preselect = id)) }, icon = { Slot { KIcon(IconName.FolderPlus) } })
        }
        Mode.Delete -> DeleteAccountDialog(account, app, onDismiss = close)
    }
}

// A falha aparece como recado na lista de códigos, que é para onde a folha fecha.
private suspend fun moveToGroup(app: AppState, id: String, groupId: String?) {
    if (!app.account.moveToGroup(id, groupId)) app.codes.pendingToast.value = "Não foi possível mover a conta."
}

@Composable
private fun Menu(account: Account, app: AppState, onMoveToGroup: () -> Unit, onDelete: () -> Unit) {
    val (title, subtitle) = accountRowTexts(account, inSingleServiceGroup = false)
    // Sem segredo válido não há código nem QR: copiar e mostrar ficam desligados (editar e excluir seguem).
    val usable = remember(account) { runCatching { account.params() }.isSuccess }
    val state = if (usable) ListItemState.Rest else ListItemState.Disabled
    val close = { app.pop(); Unit }
    val scope = rememberCoroutineScope()
    val lit by app.litBounds.collectAsState()
    DisposableEffect(Unit) { onDispose { app.litBounds.value = null } }
    BottomSheet(title, onDismiss = close, handleGap = KlefkiSpacing.s1, scrimHole = lit, header = {
        ListItem(title, supporting = subtitle, emphasis = ListItemEmphasis.Strong, icon = { ServiceIcon(account.issuer) })
        Divider(KlefkiSpacing.s2)
    }) {
        ListItem("Copiar código", onClick = { app.codes.copy(account.id); close() }, state = state, icon = { Slot { KIcon(IconName.Copy) } })
        ListItem("Editar", onClick = { app.replace(Route.EditAccount(account.id)) }, icon = { Slot { KIcon(IconName.Pencil) } })
        ListItem(
            if (account.pinned) "Desafixar" else "Fixar no topo",
            onClick = {
                scope.launch {
                    val pin = !account.pinned
                    if (!app.account.setPinned(account.id, pin)) {
                        app.codes.pendingToast.value = if (pin) "Não foi possível fixar a conta." else "Não foi possível desafixar a conta."
                    }
                    close()
                }
            },
            icon = { Slot { KIcon(if (account.pinned) IconName.PinOff else IconName.Pin) } },
        )
        ListItem("Mover para grupo", onClick = onMoveToGroup, icon = { Slot { KIcon(IconName.FolderInput) } })
        ListItem(
            "Mostrar segredo",
            supporting = "Pede o desbloqueio",
            onClick = { app.replace(Route.ShowSecret(account.id)) },
            state = state,
            icon = { Slot { KIcon(IconName.Eye) } },
        )
        ListItem("Reordenar contas", onClick = { app.replace(Route.Reorder) }, icon = { Slot { KIcon(IconName.GripVertical) } })
        Divider(KlefkiSpacing.s3)
        ListItem("Excluir", onClick = onDelete, tone = ListItemTone.Danger, icon = { Slot { KIcon(IconName.Trash) } })
    }
}

@Composable
private fun Divider(margin: Dp) =
    Box(Modifier.padding(vertical = margin).fillMaxWidth().height(1.dp).background(KlefkiColors.line))

// Confirmação de excluir (frame 4.5), da folha e da tela de edição: pede o nome da conta, exclui e volta à lista,
// que mostra "Conta X excluída" com Desfazer.
@Composable
internal fun DeleteAccountDialog(account: Account, app: AppState, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    Dialog(
        "Excluir ${account.displayName}?",
        onDismiss = onDismiss,
        actions = {
            Button("Cancelar", onDismiss, tone = ButtonTone.Ghost)
            Button(
                "Excluir",
                {
                    scope.launch {
                        if (!app.account.delete(account.id)) app.codes.pendingToast.value = DELETE_FAILED
                        app.popTo(Route.Codes)
                    }
                },
                tone = ButtonTone.Danger,
            )
        },
    ) {
        BasicText(
            "A conta deixa de gerar códigos neste aparelho. Você pode desfazer por alguns segundos; depois disso o segredo só volta com um backup.",
            style = KlefkiType.md.copy(color = KlefkiColors.inkDim),
        )
    }
}
