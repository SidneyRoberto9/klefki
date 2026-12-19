package dev.sid.klefki.ui.screens.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.sid.klefki.cloud.VaultMerge
import dev.sid.klefki.model.Account
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.components.BottomActionBar
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.EmptyState
import dev.sid.klefki.ui.components.IconButton
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.Snackbar
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.components.accountsLabel
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val NOTICE_MILLIS = 3_000L
private const val GONE_FOR_GOOD = "O segredo some deste aparelho e da nuvem. Só volta com um backup."

/** Dias até a conta sair da lixeira de vez (pelo menos 1). */
internal fun trashDaysLeft(trashedAt: Long, now: Long): Long =
    ((trashedAt + VaultMerge.TRASH_SECONDS - now + 86_399) / 86_400).coerceAtLeast(1)

// Ajustes › Lixeira: as contas excluídas, a mais recente no topo, com Restaurar e Apagar de vez; Esvaziar embaixo.
@Composable
fun TrashScreen(app: AppState) {
    val trash = app.repo.vault.collectAsState().value.trash.sortedByDescending { it.trashUpdatedAt }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf<Account?>(null) }
    var emptying by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MILLIS)
            notice = null
        }
    }
    fun act(failure: String, success: String? = null, block: suspend () -> Boolean) {
        scope.launch { notice = if (block()) success else failure }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
            TopBar("Lixeira", onBack = { app.pop() }, scrolled = scroll.value > 0)
            Box(Modifier.weight(1f)) {
                if (trash.isEmpty()) {
                    EmptyState("A lixeira está vazia", "Contas excluídas ficam aqui por 90 dias.", Modifier.align(Alignment.Center))
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                        BasicText(
                            "Contas excluídas ficam aqui por 90 dias. Depois somem deste e dos outros aparelhos.",
                            Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
                            style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
                        )
                        trash.forEach { a ->
                            val days = trashDaysLeft(a.trashUpdatedAt, app.clock())
                            ListItem(
                                a.displayName,
                                supporting = if (days == 1L) "Some em 1 dia" else "Some em $days dias",
                                icon = { ServiceIcon(a.issuer) },
                                trailing = {
                                    Row {
                                        IconButton(IconName.History, "Restaurar ${a.displayName}", {
                                            act("Não foi possível restaurar a conta.", "Conta ${a.displayName} restaurada") { app.account.restore(a.id) }
                                        })
                                        IconButton(IconName.Trash, "Apagar ${a.displayName} de vez", { removing = a })
                                    }
                                },
                            )
                        }
                    }
                }
                notice?.let { Snackbar(it, Modifier.align(Alignment.BottomCenter).padding(KlefkiSpacing.s4)) }
            }
            if (trash.isNotEmpty()) {
                BottomActionBar {
                    Button("Esvaziar lixeira", { emptying = true }, width = ButtonWidth.Full, tone = ButtonTone.Secondary)
                }
            }
        }
        removing?.let { a ->
            Dialog(
                "Apagar ${a.displayName} de vez?",
                onDismiss = { removing = null },
                actions = {
                    Button("Cancelar", { removing = null }, tone = ButtonTone.Ghost)
                    Button("Apagar de vez", {
                        removing = null
                        act("Não foi possível apagar a conta.") { app.account.deleteForever(a.id) }
                    }, tone = ButtonTone.Danger)
                },
            ) {
                BasicText(GONE_FOR_GOOD, style = KlefkiType.md.copy(color = KlefkiColors.inkDim))
            }
        }
        if (emptying) {
            Dialog(
                "Esvaziar a lixeira?",
                onDismiss = { emptying = false },
                actions = {
                    Button("Cancelar", { emptying = false }, tone = ButtonTone.Ghost)
                    Button("Esvaziar", {
                        emptying = false
                        act("Não foi possível esvaziar a lixeira.") { app.account.emptyTrash() }
                    }, tone = ButtonTone.Danger)
                },
            ) {
                val count = accountsLabel(trash.size)
                BasicText(
                    "$count ${if (trash.size == 1) "some" else "somem"} deste aparelho e da nuvem. Só ${if (trash.size == 1) "volta" else "voltam"} com um backup.",
                    style = KlefkiType.md.copy(color = KlefkiColors.inkDim),
                )
            }
        }
    }
}
