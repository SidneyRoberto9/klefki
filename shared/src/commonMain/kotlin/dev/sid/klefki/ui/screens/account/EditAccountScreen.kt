package dev.sid.klefki.ui.screens.account

import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import dev.sid.klefki.ui.components.DiscardDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.IconButton
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ListItemTone
import dev.sid.klefki.ui.components.SectionLabel
import dev.sid.klefki.ui.components.TextField
import dev.sid.klefki.ui.components.TextFieldState
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.screens.add.SAVE_FAILED
import dev.sid.klefki.ui.screens.add.label
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.launch

// Editar conta (frames 4.2 e 4.5): serviço, conta e apelido; o segredo e os parâmetros vêm do QR e não mudam.
// Salvar fica na barra de cima, desligado sem nome de serviço ou sem mudanças. Excluir conta pede confirmação.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun EditAccountScreen(id: String, app: AppState) {
    val vault by app.repo.vault.collectAsState()
    val account = vault.accounts.firstOrNull { it.id == id }
    LaunchedEffect(account == null) {
        if (account == null && app.route.value == Route.EditAccount(id)) app.pop()
    }
    if (account == null) return
    var form by remember(id) { mutableStateOf(EditForm(account)) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    // A nuvem pode mudar a conta com a tela aberta: o que a pessoa não digitou acompanha, e isso não é uma edição dela.
    LaunchedEffect(account) { form = form.rebase(account) }
    val dirty = form.touched
    val back: () -> Unit = { if (dirty) confirmDiscard = true else app.pop() }
    BackHandler(enabled = dirty && !confirmDiscard && !confirmDelete, onBack = back)
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    fun save() {
        saving = true
        failure = null
        scope.launch {
            if (app.account.save(form)) app.pop() else failure = SAVE_FAILED
            saving = false
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(KlefkiColors.ground).imePadding()) {
            TopBar(
                title = "Editar conta",
                onBack = back,
                scrolled = scroll.value > 0,
                actions = {
                    Box(Modifier.padding(end = KlefkiSpacing.s2)) {
                        Button(
                            "Salvar",
                            ::save,
                            state = when {
                                saving -> ButtonState.Loading
                                form.canSave -> ButtonState.Rest
                                else -> ButtonState.Disabled
                            },
                        )
                    }
                },
            )
            Column(Modifier.weight(1f).verticalScroll(scroll)) {
            Column(
                Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
            ) {
                failure?.let { Banner(it, tone = BannerTone.Danger) }
                TextField(
                    form.issuer,
                    { form = form.copy(issuer = it) },
                    "Serviço",
                    state = if (form.issuerMissing) TextFieldState.Error else TextFieldState.Rest,
                    placeholder = "Nome do serviço",
                    imeAction = ImeAction.Next,
                    helper = if (form.issuerMissing) "Dê um nome ao serviço." else "Aparece em negrito na lista",
                )
                TextField(form.label, { form = form.copy(label = it) }, "Conta", helper = "Só para você reconhecer a conta", imeAction = ImeAction.Next)
                TextField(
                    form.nickname,
                    { form = form.copy(nickname = it) },
                    "Apelido",
                    placeholder = "Ex.: Pessoal",
                    helper = "Opcional. Aparece na lista junto ao e-mail",
                    onDone = { if (form.canSave && !saving) save() },
                )
                Banner(
                    "TOTP · ${account.periodSeconds} s · ${account.digits} dígitos · ${account.algorithm.label}. Vêm do QR e não mudam.",
                    tone = BannerTone.Info,
                )
            }
            // Frame 4.2, seção Sites: linhas de ponta a ponta; o endereço quebra em vez de cortar (R16).
            if (account.sites.isNotEmpty()) {
                SectionLabel("Sites")
                BasicText(
                    "Ligados ao enviar um código. Abrem esta conta direto em qualquer computador.",
                    Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s2),
                    style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
                )
                account.sites.forEach { origin ->
                    val host = origin.removePrefix("https://")
                    ListItem(
                        host,
                        titleMaxLines = Int.MAX_VALUE,
                        icon = { KIcon(IconName.Globe) },
                        trailing = {
                            IconButton(IconName.X, "Remover $host", {
                                scope.launch { if (!app.account.removeSite(id, origin)) failure = SAVE_FAILED }
                            })
                        },
                    )
                }
            }
            }
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = KlefkiSpacing.s2)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(KlefkiColors.line))
                Box(Modifier.height(KlefkiSpacing.s2))
                ListItem(
                    "Excluir conta",
                    onClick = { confirmDelete = true },
                    tone = ListItemTone.Danger,
                    icon = { KIcon(IconName.Trash) },
                )
            }
        }
        if (confirmDiscard) DiscardDialog(onKeep = { confirmDiscard = false }, onDiscard = { app.pop() })
        if (confirmDelete) DeleteAccountDialog(account, app, onDismiss = { confirmDelete = false })
    }
}
