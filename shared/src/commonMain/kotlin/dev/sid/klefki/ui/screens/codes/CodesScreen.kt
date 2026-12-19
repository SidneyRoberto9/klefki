package dev.sid.klefki.ui.screens.codes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.AccountRow
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.GroupHeader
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
import dev.sid.klefki.ui.screens.account.displayName
import dev.sid.klefki.ui.screens.cloud.CloudAskDialog
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.LocalReduceMotion
import dev.sid.klefki.ui.theme.rememberEnter
import dev.sid.klefki.ui.components.accountsLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val SNACKBAR_MILLIS = 3_000L

// Quanto esperar a conta nova aparecer em `items` (o cofre já a tem; a lista a recebe um instante depois) antes de desistir de rolar.
private const val REVEAL_WAIT_MILLIS = 1_000L

// "Conta X excluída" fica 8 s na tela, para dar tempo ao Desfazer (frame 4.6).
private const val UNDO_MILLIS = 8_000L

private class SnackSpec(val text: String, val action: String?, val onAction: () -> Unit)

// Lista de códigos (frames 1.1 a 1.5): barra com busca e menu, linhas que copiam ao toque, FAB que recolhe
// ao rolar para baixo, estado de primeira vez e de busca sem resultado.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CodesScreen(state: CodesState, app: AppState) {
    val items by state.items.collectAsState()
    val count by state.accountCount.collectAsState()
    val query by state.query.collectAsState()
    val searching by state.searching.collectAsState()
    val suggestion by state.suggestion.collectAsState()
    val notice by app.groups.notice.collectAsState()
    val deleted by app.account.deleted.collectAsState()
    val deleting by app.account.deleting.collectAsState()
    val route = app.route.collectAsState().value
    val warn by app.cloud.showWarning.collectAsState()
    val backupReminder by state.backupReminder.collectAsState()
    val clockWarning by state.clockWarning.collectAsState()
    val actingAccount = (route as? Route.AccountActions)?.id
    val actingGroup = (route as? Route.GroupActions)?.id
    val groupScope = rememberCoroutineScope()
    var toast by remember { mutableStateOf<String?>(null) }
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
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
        merge(state.snackbars, state.pendingToast.filterNotNull().onEach { state.pendingToast.value = null }).collectLatest {
            toast = it
            delay(SNACKBAR_MILLIS)
            toast = null
        }
    }
    LaunchedEffect(state) { state.checkClock() }
    // Os segundos restantes de cada linha saem daqui; só o relógio da linha o lê, a lista de itens não muda a cada segundo.
    val clockNow = remember(state) { mutableLongStateOf(state.clockSeconds()) }
    LaunchedEffect(state) { state.tick.collect { clockNow.longValue = it } }
    LaunchedEffect(notice) {
        if (notice != null) {
            // Este recado traz o Desfazer: o tempo acompanha a acessibilidade.
            delay(app.platform.accessibleTimeoutMillis(SNACKBAR_MILLIS))
            app.groups.clearNotice()
        }
    }
    LaunchedEffect(deleted) {
        if (deleted != null) {
            delay(app.platform.accessibleTimeoutMillis(UNDO_MILLIS))
            app.account.clear()
        }
    }
    LaunchedEffect(listState) {
        var last = 0
        snapshotFlow { listState.firstVisibleItemIndex * 100_000 + listState.firstVisibleItemScrollOffset }.collect {
            fabExpanded = it <= 0 || it < last
            last = it
        }
    }

    val rows = items
    val firstRun = count == 0
    val noResults = !firstRun && rows.isEmpty() && query.isNotBlank()
    val layout = remember(rows) { groupLayout(rows) }
    // Itens que vêm antes das linhas na LazyColumn: o rótulo "N contas" da busca e o convite para agrupar.
    // Com grupos na busca o cabeçalho já traz a contagem ("3 de 5"); o rótulo só vale sem eles.
    val showCount = searching && query.isNotBlank() && rows.none { it is CodesItem.Header }
    val showSuggestion = !searching && suggestion != null
    val leading by rememberUpdatedState((if (showCount) 1 else 0) + (if (showSuggestion) 1 else 0))
    // Conta nova (Ler QR, Digitar chave): entra no fim da lista, então a lista rola até ela quando volta.
    LaunchedEffect(state) {
        state.reveal.filterNotNull().collect { id ->
            val list = withTimeoutOrNull(REVEAL_WAIT_MILLIS) { state.items.first { l -> l.any { it is CodesItem.Row && it.account.id == id } } }
            state.reveal.value = null
            val at = list?.indexOfFirst { it is CodesItem.Row && it.account.id == id } ?: return@collect
            withFrameNanos { }
            if (reduceMotion) listState.scrollToItem(leading + at) else listState.animateScrollToItem(leading + at)
        }
    }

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
                    IconButton(IconName.Settings, "Ajustes", { app.push(Route.Settings) })
                })
            }
            // Mudanças sem envio há 3 dias (frame 1.1): "Ver" abre Ajustes › Nuvem; some quando um envio dá certo.
            if (warn && !searching) {
                Banner(
                    app.cloudUi.unsavedText(app.repo.vault.value.cloud?.dirtySince ?: 0L),
                    Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s2),
                    tone = BannerTone.Info,
                    actionLabel = "Ver",
                    onAction = { app.push(Route.Cloud) },
                )
            }
            // Relógio errado recusa todos os códigos (TOTP-002): fica preso, sem dispensa; "Ajustar" abre data e hora do sistema.
            clockWarning?.takeIf { !firstRun && !searching }?.let {
                Banner(
                    it,
                    Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s2),
                    actionLabel = "Ajustar",
                    onAction = state::openDateSettings,
                    onDismiss = state::dismissClockWarning,
                )
            }
            // Sem nuvem e sem backup há 30 dias (BACKUP-004): convite dispensável por 30 dias.
            if (backupReminder && !searching) {
                Banner(
                    "Suas contas estão só neste aparelho. Ative a nuvem ou salve um backup para não perdê-las.",
                    Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s2),
                    tone = BannerTone.Info,
                    actionLabel = "Fazer backup",
                    onAction = { app.push(Route.ExportBackup) },
                    onDismiss = state::dismissBackupReminder,
                )
            }
            when {
                firstRun -> FirstRun(
                    onAdd = { app.push(Route.AddChoice) },
                    onImport = { app.push(Route.Import) },
                    onCloud = { app.push(Route.CloudRestore) },
                )
                noResults -> NoResults(query.trim(), onAdd = { app.push(Route.AddChoice) })
                else -> {
                    // Contas que já existem (inclusive as de grupos fechados) não animam ao aparecer; só as novas.
                    val seen = remember { app.repo.vault.value.accounts.mapTo(HashSet()) { it.id } }
                    // Conta excluída sai de "vistas": se o Desfazer a devolver, ela volta com fade e subida.
                    LaunchedEffect(count) { seen.retainAll(app.repo.vault.value.accounts.mapTo(HashSet()) { it.id }) }
                    // Abrir: 200 ms ease-out com 20 ms de atraso por linha; fechar: 160 ms, todas juntas.
                    // O resto da lista desliza junto (placement) em vez de pular.
                    val move = if (reduceMotion) null else tween<IntOffset>(200, easing = EaseOut)
                    val exit = if (reduceMotion) null else tween<Float>(160, easing = EaseOut)
                    // A conta excluída colapsa em 200 ms (frame 4.6); as demais saídas seguem em 160 ms.
                    val exitDeleted = if (reduceMotion) null else tween<Float>(200, easing = EaseOut)
                    fun enter(index: Int) = if (reduceMotion) null else tween<Float>(200, index * 20, EaseOut)
                    LazyColumn(
                        Modifier.fillMaxSize().testTag("codes-list"),
                        state = listState,
                        contentPadding = PaddingValues(bottom = 104.dp),
                    ) {
                        val found = rows.count { it is CodesItem.Row }
                        if (showCount) {
                            item(key = "count") {
                                SectionLabel(
                                    accountsLabel(found),
                                    Modifier.animateItem(fadeInSpec = enter(0), placementSpec = move, fadeOutSpec = exit),
                                )
                            }
                        }
                        if (showSuggestion) {
                            item(key = "suggestion") {
                                val current = suggestion
                                if (current != null) {
                                    Banner(
                                        current.text,
                                        Modifier
                                            .animateItem(fadeInSpec = enter(0), placementSpec = move, fadeOutSpec = exit)
                                            .padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s2),
                                        tone = BannerTone.Info,
                                        actionLabel = "Agrupar",
                                        onAction = { groupScope.launch { app.groups.acceptSuggestion(current) } },
                                        onDismiss = { groupScope.launch { app.groups.dismissSuggestion() } },
                                    )
                                }
                            }
                        }
                        items(rows, key = { it.key }) { item ->
                            val end = item.key in layout.groupEnds
                            // A linha ou o cabeçalho do menu aberto fica aceso por cima do véu da folha (frames 4.1 e 1.8).
                            val litRow = item is CodesItem.Row && item.account.id == actingAccount
                            val lit = litRow || (item is CodesItem.Header && item.group.id == actingGroup)
                            val motion = Modifier
                                .then(if (lit) Modifier.onGloballyPositioned { app.litBounds.value = it.boundsInRoot() } else Modifier)
                                .animateItem(fadeInSpec = enter(layout.cascade[item.key] ?: 0), placementSpec = move, fadeOutSpec = if (item.key == deleting) exitDeleted else exit)
                                .drawWithContent {
                                    drawContent()
                                    if (lit) {
                                        drawLine(KlefkiColors.lineHover, Offset(0f, 0.5f), Offset(size.width, 0.5f), 1.dp.toPx())
                                        drawLine(KlefkiColors.lineHover, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1.dp.toPx())
                                    }
                                    if (end) {
                                        val inset = KlefkiSpacing.s4.toPx()
                                        drawLine(KlefkiColors.line, Offset(inset, size.height - 0.5f), Offset(size.width - inset, size.height - 0.5f), 1.dp.toPx())
                                    }
                                }
                            when (item) {
                                is CodesItem.Header -> GroupHeader(
                                    group = item.group,
                                    count = item.count,
                                    singleIssuer = item.singleIssuer,
                                    // Na busca o grupo aparece aberto à força; tocar nele não mexe no estado salvo.
                                    onToggle = { if (item.matched == null) groupScope.launch { app.groups.toggle(item.group.id) } },
                                    onMenu = { app.push(Route.GroupActions(item.group.id)) },
                                    modifier = motion,
                                    matched = item.matched,
                                )
                                is CodesItem.Row -> EnterFade(item.key, seen, motion) {
                                    AccountRow(
                                        account = item.account,
                                        code = item.code.orEmpty(),
                                        secondsLeft = { secondsLeftIn(item.account.periodSeconds, clockNow.longValue) },
                                        copied = item.copied,
                                        inSingleServiceGroup = item.inSingleServiceGroup,
                                        // Segredo inválido não gera código: o toque abre a edição em vez de copiar.
                                        onCopy = { if (item.code == null) app.push(Route.EditAccount(item.account.id)) else state.copy(item.account.id) },
                                        onMenu = { app.push(Route.AccountActions(item.account.id)) },
                                        invalid = item.code == null,
                                        lit = litRow,
                                        highlight = if (searching) query.fold() else "",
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
            val created = notice
            val removed = deleted
            val snack = when {
                removed != null -> SnackSpec("Conta ${removed.account.displayName} na lixeira", "Desfazer") {
                    groupScope.launch {
                        if (!app.account.undoDelete(removed)) {
                            app.account.clear()
                            state.pendingToast.value = "Não foi possível desfazer."
                        }
                    }
                }
                created != null -> SnackSpec(created.text, "Desfazer") { groupScope.launch { app.groups.undo(created) } }
                else -> toast?.let { SnackSpec(it, null) {} }
            }
            // O recado sai em 160 ms (fade + desce 16 dp) segurando o último conteúdo; com movimento reduzido some direto.
            val last = remember { arrayOfNulls<SnackSpec>(1) }
            if (snack != null) last[0] = snack
            val exitSnack = if (reduceMotion) ExitTransition.None else fadeOut(tween(160, easing = EaseOut)) +
                slideOutVertically(tween(160, easing = EaseOut)) { with(density) { 16.dp.roundToPx() } }
            AnimatedVisibility(snack != null, Modifier.fillMaxWidth(), enter = EnterTransition.None, exit = exitSnack) {
                (snack ?: last[0])?.let { Snackbar(it.text, Modifier.fillMaxWidth(), actionLabel = it.action, onAction = it.onAction) }
            }
            if (!firstRun && !noResults && !searching) {
                Fab("Adicionar conta", { app.push(Route.AddChoice) }, expanded = fabExpanded)
            }
        }
        if (route == Route.Codes) CloudAskDialog(app)
    }
}

// Conta nova na lista: fade com subida de 8dp em 160 ms. As que já estavam (ou já foram vistas) não animam.
@Composable
private fun EnterFade(key: String, seen: MutableSet<String>, modifier: Modifier, content: @Composable () -> Unit) {
    val animate = remember { key !in seen }
    SideEffect { seen += key }
    val enter = if (animate) rememberEnter(160).value else 1f
    Box(
        modifier.graphicsLayer {
            alpha = enter
            translationY = 8.dp.toPx() * (1f - enter)
        },
    ) { content() }
}

@Composable
private fun FirstRun(onAdd: () -> Unit, onImport: () -> Unit, onCloud: () -> Unit) {
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 64.dp), contentAlignment = Alignment.Center) {
        EmptyState(
            title = "Nenhuma conta ainda",
            body = "Ative a verificação em duas etapas no serviço e leia o QR.",
            action = {
                Column(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3)) {
                    Button("Adicionar conta", onAdd, width = ButtonWidth.Full, icon = IconName.Plus)
                    Button("Importar backup", onImport, tone = ButtonTone.Secondary, width = ButtonWidth.Full, icon = IconName.FileUp)
                    Button("Restaurar da nuvem", onCloud, tone = ButtonTone.Ghost, width = ButtonWidth.Full, icon = IconName.Cloud)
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

// Posição de cada linha dentro do grupo (a cascata de 20 ms) e a última linha de cada grupo (leva o fio que o fecha).
private class GroupLayout(val cascade: Map<String, Int>, val groupEnds: Set<String>)

private fun groupLayout(items: List<CodesItem>): GroupLayout {
    val cascade = HashMap<String, Int>()
    val ends = HashSet<String>()
    var index = 0
    items.forEachIndexed { i, item ->
        if (item is CodesItem.Header) index = 0
        if (item is CodesItem.Row && item.inGroup) cascade[item.key] = index++
        val member = item is CodesItem.Header || (item is CodesItem.Row && item.inGroup)
        val next = items.getOrNull(i + 1)
        val continues = next is CodesItem.Row && next.inGroup
        if (member && !continues) ends += item.key
    }
    return GroupLayout(cascade, ends)
}
