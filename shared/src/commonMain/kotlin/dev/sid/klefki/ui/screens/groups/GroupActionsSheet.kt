package dev.sid.klefki.ui.screens.groups

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sid.klefki.model.Group
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.BottomSheet
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ListItemTone
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.TextField
import dev.sid.klefki.ui.components.Slot
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiShapes
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.screens.codes.isSingleService
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.components.accountsLabel
import kotlinx.coroutines.launch

private enum class Mode { Menu, Rename, Delete }

// Menu do grupo (frame 1.8) e os dois diálogos que ele abre (renomear e excluir, frame 1.9). Compor dentro de
// um container de tela cheia, depois da lista, quando a rota do topo é GroupActions(id).
@Composable
fun GroupActionsSheet(id: String, app: AppState) {
    val vault by app.repo.vault.collectAsState()
    val group = vault.groups.firstOrNull { it.id == id }
    var mode by remember { mutableStateOf(Mode.Menu) }
    val scope = rememberCoroutineScope()
    val lit by app.litBounds.collectAsState()
    DisposableEffect(Unit) { onDispose { app.litBounds.value = null } }
    val close = { app.pop(); Unit }
    // Sai só se esta ainda é a rota do topo: o grupo que some (excluir, desfazer) dispara o LaunchedEffect
    // abaixo e o pop explícito logo depois do mesmo gesto; sem a guarda os dois desempilhariam.
    val closeIfStillOpen = {
        if (app.route.value == Route.GroupActions(id)) app.pop()
        Unit
    }
    LaunchedEffect(group == null) {
        if (group == null) closeIfStillOpen()
    }
    if (group == null) return
    val members = vault.accounts.filter { it.groupId == id }
    val count = accountsLabel(members.size)
    when (mode) {
        Mode.Menu -> BottomSheet(group.name, onDismiss = close, scrimHole = lit, header = { SheetHeader(group, members.map { it.issuer }, count) }) {
            ListItem("Renomear", onClick = { mode = Mode.Rename }, icon = { Slot { KIcon(IconName.Pencil) } })
            ListItem("Escolher contas", onClick = { app.pop(); app.push(Route.CreateGroup(id)) }, icon = { Slot { KIcon(IconName.FolderPlus) } })
            Box(Modifier.padding(vertical = KlefkiSpacing.s2).fillMaxWidth().height(1.dp).background(KlefkiColors.line))
            ListItem(
                "Excluir grupo",
                supporting = if (members.size == 1) "A conta continua na lista" else "As ${members.size} contas continuam na lista",
                onClick = { mode = Mode.Delete },
                tone = ListItemTone.Danger,
                icon = { Slot { KIcon(IconName.Trash) } },
            )
        }
        Mode.Rename -> RenameDialog(group.name, onDismiss = close) { name ->
            scope.launch {
                app.groups.rename(id, name)
                closeIfStillOpen()
            }
        }
        Mode.Delete -> Dialog(
            "Excluir o grupo ${group.name}?",
            onDismiss = close,
            actions = {
                Button("Cancelar", close, tone = ButtonTone.Ghost)
                Button(
                    "Excluir grupo",
                    {
                        scope.launch {
                            app.groups.delete(id)
                            closeIfStillOpen()
                        }
                    },
                    tone = ButtonTone.Danger,
                )
            },
        ) {
            BasicText(
                if (members.size == 1) "A conta continua na lista, fora de grupo." else "As ${members.size} contas continuam na lista, fora de grupo.",
                style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
            )
        }
    }
}

@Composable
private fun SheetHeader(group: Group, issuers: List<String>, count: String) {
    val single = isSingleService(issuers)
    Column {
        Row(
            Modifier.fillMaxWidth().padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s3, bottom = KlefkiSpacing.s5),
            horizontalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (single) {
                ServiceIcon(issuers.first())
            } else {
                Box(
                    Modifier.size(40.dp).background(KlefkiColors.surface2, RoundedCornerShape(KlefkiShapes.control)),
                    contentAlignment = Alignment.Center,
                ) { KIcon(IconName.Folder, size = 20.dp, tint = KlefkiColors.inkDim) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(
                    group.name,
                    style = KlefkiType.md.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText("Grupo · $count", style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(KlefkiColors.line))
        Box(Modifier.height(KlefkiSpacing.s2))
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Dialog(
        "Renomear grupo",
        onDismiss = onDismiss,
        actions = {
            Button("Cancelar", onDismiss, tone = ButtonTone.Ghost)
            Button("Salvar", { onSave(name) }, state = if (name.isBlank()) ButtonState.Disabled else ButtonState.Rest)
        },
    ) {
        TextField(name, { name = it }, label = "Nome do grupo", modifier = Modifier.focusRequester(focus), onDone = { if (name.isNotBlank()) onSave(name) })
    }
}
