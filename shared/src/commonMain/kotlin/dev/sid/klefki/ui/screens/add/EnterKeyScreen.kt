package dev.sid.klefki.ui.screens.add

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import dev.sid.klefki.ui.components.DiscardDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.sid.klefki.model.Account
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.BottomActionBar
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.IconButton
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.SegmentedChoice
import dev.sid.klefki.ui.components.TextField
import dev.sid.klefki.ui.components.TextFieldState
import dev.sid.klefki.ui.components.TextFieldVariant
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.launch

private const val SECRET_HELPER = "Chave Base32 que o serviço mostra junto do QR. Fica só neste aparelho, cifrada."

private val DIGITS = TotpParams.DIGITS.toList()
private val ALGORITHMS = listOf(HashAlgorithm.SHA1, HashAlgorithm.SHA256, HashAlgorithm.SHA512)

// Digitar chave (frames 3.3 e 3.5). A chave é validada enquanto se digita, mas o motivo só aparece depois que o
// campo perde o foco (ou depois de colar), para não acusar erro a quem ainda está digitando.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun EnterKeyScreen(app: AppState) {
    var form by remember { mutableStateOf(EnterKeyForm()) }
    var secretHadFocus by remember { mutableStateOf(false) }
    var secretLeft by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var duplicate by remember { mutableStateOf<Pair<ParsedAccount, Account>?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val dirty = form != EnterKeyForm()
    val back: () -> Unit = { if (dirty && !saving) confirmDiscard = true else app.pop() }
    BackHandler(enabled = dirty && !saving && !confirmDiscard && duplicate == null, onBack = back)
    val scroll = rememberScrollState()
    val firstField = remember { FocusRequester() }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { firstField.requestFocus() }
    // Abrir o Avançado com o teclado em cima: leva as opções à vista (sem animar com "Remover animações").
    val reduceMotion = LocalReduceMotion.current
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        if (reduceMotion) scroll.scrollTo(scroll.maxValue) else scroll.animateScrollTo(scroll.maxValue)
    }

    val reason = form.secretError.takeIf { secretLeft }
    fun save() {
        saving = true
        failure = null
        val p = form.toParsed()
        scope.launch {
            failure = app.saveNew(p) { duplicate = p to it }
            saving = false
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
            TopBar(
                title = "Digitar chave",
                onBack = back,
                scrolled = scroll.value > 0,
                actions = { IconButton(IconName.Scan, "Ler QR", { app.replace(Route.ScanQr) }) },
            )
            Column(Modifier.weight(1f).verticalScroll(scroll)) {
                Column(
                    Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2),
                    verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s4),
                ) {
                    failure?.let { Banner(it, tone = BannerTone.Danger) }
                    TextField(form.issuer, { form = form.copy(issuer = it) }, "Serviço", Modifier.focusRequester(firstField), placeholder = "ex.: GitHub", imeAction = ImeAction.Next)
                    TextField(form.label, { form = form.copy(label = it) }, "Conta", placeholder = "usuário ou e-mail", imeAction = ImeAction.Next)
                    TextField(
                        form.secret,
                        { form = form.copy(secret = normalizeSecret(it)) },
                        "Segredo",
                        Modifier.onFocusChanged {
                            if (it.hasFocus) secretHadFocus = true else if (secretHadFocus) secretLeft = true
                        },
                        state = if (reason != null) TextFieldState.Error else TextFieldState.Rest,
                        variant = TextFieldVariant.Secret,
                        placeholder = "JBSW Y3DP EHPK 3PXP",
                        helper = reason ?: SECRET_HELPER,
                        onDone = { if (form.canSave && !saving) save() },
                        action = {
                            IconButton(IconName.Paste, "Colar", {
                                clipboard.getText()?.text?.let {
                                    form = form.copy(secret = normalizeSecret(it))
                                    secretLeft = true
                                }
                            })
                        },
                    )
                }
                Box(Modifier.height(KlefkiSpacing.s4))
                Advanced(form, open, { open = !open }, { form = it })
            }
            BottomActionBar {
                Button(
                    "Salvar conta",
                    ::save,
                    width = ButtonWidth.Full,
                    state = when {
                        saving -> ButtonState.Loading
                        form.canSave -> ButtonState.Rest
                        else -> ButtonState.Disabled
                    },
                )
            }
        }
        if (confirmDiscard) DiscardDialog(onKeep = { confirmDiscard = false }, onDiscard = { app.pop() })
        duplicate?.let { (p, existing) ->
            DuplicateDialog(p, existing, app, onDismiss = { duplicate = null }, onFailed = {
                duplicate = null
                failure = SAVE_FAILED
            })
        }
    }
}

// "Avançado" (TOTP · 6 dígitos · 30 s · SHA-1): faixa de borda a borda que abre dígitos, período e algoritmo.
@Composable
private fun Advanced(form: EnterKeyForm, open: Boolean, onToggle: () -> Unit, onChange: (EnterKeyForm) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(KlefkiColors.line))
        ListItem(
            "Avançado",
            Modifier.semantics { stateDescription = if (open) "Aberto" else "Fechado" },
            supporting = if (open) null else "TOTP · ${form.digits} dígitos · ${form.period} s · ${form.algorithm.label}",
            onClick = onToggle,
            trailing = { KIcon(if (open) IconName.ChevronUp else IconName.ChevronDown) },
        )
        if (open) {
            Column(
                Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s1, bottom = KlefkiSpacing.s4),
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
            ) {
                SegmentedChoice("Dígitos", DIGITS.map { "$it" }, DIGITS.indexOf(form.digits), { onChange(form.copy(digits = DIGITS[it])) })
                TextField(
                    form.period,
                    { onChange(form.copy(period = it.filter(Char::isDigit).take(3))) },
                    "Período",
                    state = if (form.periodError != null) TextFieldState.Error else TextFieldState.Rest,
                    helper = form.periodError ?: "Em segundos, de 15 a 120.",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                SegmentedChoice("Algoritmo", ALGORITHMS.map { it.label }, ALGORITHMS.indexOf(form.algorithm), { onChange(form.copy(algorithm = ALGORITHMS[it])) })
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(KlefkiColors.line))
    }
}
