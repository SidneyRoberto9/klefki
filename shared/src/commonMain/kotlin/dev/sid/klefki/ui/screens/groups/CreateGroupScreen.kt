package dev.sid.klefki.ui.screens.groups

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.components.BottomActionBar
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.Checkbox
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.SectionLabel
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.TextField
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.components.accountRowTexts
import dev.sid.klefki.ui.components.accountsLabel
import kotlinx.coroutines.launch

// Criar grupo / escolher contas (frame 1.7): nome + lista de todas as contas com caixa de seleção. Quem já está
// em outro grupo mostra "em <grupo> · <conta>" e muda para este ao salvar (cada conta tem um grupo só).
// editId != null = editar: começa com o nome e os membros atuais. preselect = conta que já vem marcada ("Novo grupo" do menu da conta).
@Composable
fun CreateGroupScreen(app: AppState, editId: String?, preselect: String? = null) {
    val vault by app.repo.vault.collectAsState()
    val editing = remember { editId?.let { id -> vault.groups.firstOrNull { it.id == id } } }
    var name by remember { mutableStateOf(editing?.name.orEmpty()) }
    var selected by remember { mutableStateOf(editing?.let { g -> vault.accounts.filter { it.groupId == g.id }.mapTo(HashSet()) { it.id } } ?: setOfNotNull(preselect)) }
    val scope = rememberCoroutineScope()
    val groupNames = vault.groups.associate { it.id to it.name }
    val ready = name.isNotBlank() && selected.isNotEmpty()
    val count = accountsLabel(selected.size)
    val verb = if (editing == null) "Criar grupo" else "Salvar"
    val label = if (selected.isEmpty()) verb else "$verb · $count"
    fun save() {
        val ids = vault.accounts.map { it.id }.filter { it in selected }
        scope.launch {
            app.groups.save(editId, name, ids)
            app.pop()
        }
    }

    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        TopBar(title = if (editing == null) "Novo grupo" else "Escolher contas", onBack = { app.pop() })
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    TextField(
                        name,
                        { name = it },
                        label = "Nome do grupo",
                        placeholder = "Ex.: Trabalho",
                        modifier = Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2),
                        onDone = { if (ready) save() },
                    )
                }
                item { SectionLabel("contas · as de outro grupo mudam para este") }
                items(vault.accounts, key = { it.id }) { a ->
                    val other = a.groupId?.takeIf { it != editing?.id }?.let(groupNames::get)
                    val (title, sub) = accountRowTexts(a, inSingleServiceGroup = false)
                    val supporting = if (other != null) listOfNotNull("em $other", sub).joinToString(" · ") else sub
                    ListItem(
                        title = title,
                        supporting = supporting,
                        supportingMaxLines = 1,
                        supportingOverflow = TextOverflow.MiddleEllipsis,
                        onClick = { selected = if (a.id in selected) selected - a.id else selected + a.id },
                        icon = { ServiceIcon(a.issuer) },
                        trailing = { Checkbox(a.id in selected, null) },
                    )
                }
            }
        }
        BottomActionBar {
            Button(
                label,
                ::save,
                width = ButtonWidth.Full,
                state = if (ready) ButtonState.Rest else ButtonState.Disabled,
            )
        }
    }
}
