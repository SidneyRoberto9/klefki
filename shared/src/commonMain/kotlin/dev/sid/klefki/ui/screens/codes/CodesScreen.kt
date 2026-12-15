package dev.sid.klefki.ui.screens.codes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.AccountRow
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.EmptyState
import dev.sid.klefki.ui.components.Fab
import dev.sid.klefki.ui.components.IconButton
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.SearchField
import dev.sid.klefki.ui.components.SectionLabel
import dev.sid.klefki.ui.components.Snackbar
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.rememberEnter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private const val SNACKBAR_MILLIS = 3_000L

// Lista de códigos (frames 1.1 a 1.5): barra com busca e menu, linhas que copiam ao toque, FAB que recolhe
// ao rolar para baixo, estado de primeira vez e de busca sem resultado.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CodesScreen(state: CodesState, app: AppState) {
    val items by state.items.collectAsState()
    val count by state.accountCount.collectAsState()
    val query by state.query.collectAsState()
    val searching by state.searching.collectAsState()
    var toast by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    var fabExpanded by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }

    val closeSearch = {
        toast = null
        state.closeSearch()
    }
    BackHandler(enabled = searching, onBack = closeSearch)
    // Foco só ao abrir a busca; ao voltar de outra tela com a busca já preenchida o teclado não reaparece.
    LaunchedEffect(searching) { if (searching && state.query.value.isEmpty()) focus.requestFocus() }
    LaunchedEffect(state) {
        state.snackbars.collectLatest {
            toast = it
            delay(SNACKBAR_MILLIS)
            toast = null
        }
    }
    LaunchedEffect(listState) {
        var last = 0
        snapshotFlow { listState.firstVisibleItemIndex * 100_000 + listState.firstVisibleItemScrollOffset }.collect {
            fabExpanded = it <= 0 || it < last
            last = it
        }
    }

    // Segredo inválido ainda não tem linha própria (Task 7): a conta some da lista em vez de derrubá-la.
    val rows = items.filterNot { it is CodesItem.Row && it.code == null }
    val firstRun = count == 0
    val noResults = !firstRun && rows.isEmpty() && query.isNotBlank()

    Box(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        Column(Modifier.fillMaxSize()) {
            if (searching) {
                TopBar(
                    onBack = closeSearch,
                    scrolled = listState.canScrollBackward,
                    search = { SearchField(query, { state.query.value = it }, Modifier.focusRequester(focus)) },
                )
            } else {
                TopBar(title = "Códigos", scrolled = listState.canScrollBackward, actions = {
                    if (!firstRun) IconButton(IconName.Search, "Buscar", state::openSearch)
                    IconButton(IconName.MoreVertical, "Configurações", { app.push(Route.Settings) })
                })
            }
            when {
                firstRun -> FirstRun(onAdd = { app.push(Route.AddChoice) }, onImport = { app.push(Route.Import) })
                noResults -> NoResults(query.trim(), onAdd = { app.push(Route.AddChoice) })
                else -> {
                    val seen = remember { rows.mapTo(HashSet()) { it.key } }
                    LazyColumn(
                        Modifier.fillMaxSize().testTag("codes-list"),
                        state = listState,
                        contentPadding = PaddingValues(bottom = 104.dp),
                    ) {
                        if (searching && query.isNotBlank()) {
                            item(key = "count") { SectionLabel(if (rows.size == 1) "1 conta" else "${rows.size} contas") }
                        }
                        items(rows, key = { it.key }) { item ->
                            if (item is CodesItem.Row) {
                                EnterFade(item.key, seen) {
                                    AccountRow(
                                        account = item.account,
                                        code = item.code.orEmpty(),
                                        secondsLeft = item.secondsLeft,
                                        copied = item.copied,
                                        inSingleServiceGroup = false,
                                        onCopy = { state.copy(item.account.id) },
                                        onMenu = { app.push(Route.AccountActions(item.account.id)) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(KlefkiSpacing.s4),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
        ) {
            toast?.let { Snackbar(it, Modifier.fillMaxWidth()) }
            if (!firstRun && !noResults && !searching) {
                Fab("Adicionar conta", { app.push(Route.AddChoice) }, expanded = fabExpanded)
            }
        }
    }
}

// Conta nova na lista: fade com subida de 8dp em 160 ms. As que já estavam (ou já foram vistas) não animam.
@Composable
private fun EnterFade(key: String, seen: MutableSet<String>, content: @Composable () -> Unit) {
    val animate = remember { key !in seen }
    SideEffect { seen += key }
    val enter = if (animate) rememberEnter(160).value else 1f
    Box(
        Modifier.graphicsLayer {
            alpha = enter
            translationY = 8.dp.toPx() * (1f - enter)
        },
    ) { content() }
}

@Composable
private fun FirstRun(onAdd: () -> Unit, onImport: () -> Unit) {
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 64.dp), contentAlignment = Alignment.Center) {
        EmptyState(
            title = "Nenhuma conta ainda",
            body = "Ative a verificação em duas etapas no serviço e leia o QR.",
            action = {
                Column(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3)) {
                    Button("Adicionar conta", onAdd, width = ButtonWidth.Full, icon = IconName.Plus)
                    Button("Importar backup", onImport, tone = ButtonTone.Secondary, width = ButtonWidth.Full, icon = IconName.FileUp)
                }
            },
        )
    }
}

@Composable
private fun NoResults(query: String, onAdd: () -> Unit) {
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 64.dp), contentAlignment = Alignment.Center) {
        EmptyState(
            title = "Nenhuma conta com “$query”",
            body = "Confira o nome do serviço ou adicione uma conta nova.",
            action = { Button("Adicionar conta", onAdd, tone = ButtonTone.Secondary, icon = IconName.Plus) },
        )
    }
}
