package dev.sid.klefki.ui.screens.backup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sid.klefki.backup.BackupError
import dev.sid.klefki.backup.Skipped
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.BottomActionBar
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.Checkbox
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ProgressBar
import dev.sid.klefki.ui.components.SectionLabel
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.TextField
import dev.sid.klefki.ui.components.TextFieldState
import dev.sid.klefki.ui.components.TextFieldVariant
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.screens.add.displayName
import dev.sid.klefki.ui.components.accountsLabel
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.launch

private val WRONG_PASSWORD = BackupError.WrongPassword().message.orEmpty()

private fun ImportKind.icon() = when (this) {
    ImportKind.Klefki -> IconName.ShieldCheck
    ImportKind.Google -> IconName.Scan
    ImportKind.Aegis -> IconName.FileUp
    ImportKind.OtpAuth -> IconName.Paste
}

private fun ImportKind.supporting() = when (this) {
    ImportKind.Klefki -> "Arquivo .totp com senha"
    ImportKind.Google -> "Ler QR de exportação"
    ImportKind.Aegis -> "Arquivo .json"
    ImportKind.OtpAuth -> "Colar texto, um link por linha"
}

private fun ImportUi.title() = when (this) {
    is ImportUi.Paste -> ImportKind.OtpAuth.label
    is ImportUi.Preview -> "Prévia"
    is ImportUi.Importing -> "Importando"
    is ImportUi.Done, is ImportUi.Invalid -> "Importar"
    else -> "Importar backup"
}

// Importar (frames 6.3 e 6.5). Os seletores de arquivo e a leitura rodam numa corrotina desta composição:
// bloquear o app tira a tela do ar e cancela o que estiver em andamento, então nada é importado depois do bloqueio.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ImportScreen(app: AppState) {
    val state = remember { ImportState(app) }
    val ui by state.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var lastKind by remember { mutableStateOf(ImportKind.Klefki) }
    val current = ui
    val canStepBack = current !is ImportUi.Sources && current !is ImportUi.Done && !(current is ImportUi.Preview && current.kind == ImportKind.Google)
    BackHandler(enabled = canStepBack) { state.back() }

    val choose = { kind: ImportKind ->
        lastKind = kind
        if (kind == ImportKind.Google) app.replace(Route.ScanQr) else scope.launch { state.pick(kind) }
        Unit
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
            TopBar(current.title(), onBack = { if (!state.back()) app.pop() })
            when (current) {
                is ImportUi.Paste -> PasteBody(current, onPreview = { text -> scope.launch { state.readPasted(text) } })
                is ImportUi.Preview -> PreviewBody(
                    current,
                    onToggle = state::toggle,
                    onImport = { scope.launch { state.importSelected() } },
                )
                is ImportUi.Importing -> ImportingBody(current, onCancel = state::cancelImport)
                is ImportUi.Done -> DoneBody(current, onSeeAccounts = state::finish)
                is ImportUi.Invalid -> InvalidBody(
                    current,
                    onAnother = {
                        state.back()
                        choose(lastKind)
                    },
                    onCancel = { state.back() },
                )
                else -> {
                    val hasQuarantine by state.hasQuarantine.collectAsState()
                    LaunchedEffect(Unit) { state.checkQuarantine() }
                    SourcesBody(
                        state.recovering, choose,
                        onCloud = { app.push(Route.CloudRestore) },
                        onQuarantine = if (hasQuarantine) ({ scope.launch { state.recoverQuarantine() }; Unit }) else null,
                    )
                }
            }
        }
        when (current) {
            is ImportUi.Password -> PasswordDialog(current, onCancel = { state.back() }) { password -> state.openBackup(password) }
            is ImportUi.ConfirmReplace -> Dialog(
                "Substituir o cofre?",
                onDismiss = { state.cancelReplace() },
                actions = {
                    Button(
                        "Cancelar", { state.cancelReplace() }, tone = ButtonTone.Ghost,
                        state = if (current.restoring) ButtonState.Disabled else ButtonState.Rest,
                    )
                    Button(
                        "Restaurar", { scope.launch { state.confirmReplace() } },
                        state = if (current.restoring) ButtonState.Loading else ButtonState.Rest,
                    )
                },
            ) {
                BasicText(
                    if (current.mayBeIntact) MAY_BE_INTACT else "As contas deste aparelho não puderam ser lidas. Restaurar este backup as substitui.",
                    style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
                )
            }
            else -> Unit
        }
    }
}

@Composable
private fun ColumnScope.SourcesBody(recovering: Boolean, onChoose: (ImportKind) -> Unit, onCloud: () -> Unit, onQuarantine: (() -> Unit)?) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        Box(Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2)) {
            if (recovering) {
                Banner("Não foi possível abrir as contas deste aparelho. Restaurar um backup as substitui.", tone = BannerTone.Danger)
            } else {
                Banner("Contas que já existem no app são ignoradas. Nada é apagado.", tone = BannerTone.Info)
            }
        }
        SectionLabel("origem")
        // Com o cofre ilegível só entra o que restaura o cofre inteiro: a nuvem e o backup do Klefki (este pede a
        // confirmação de substituir antes de gravar). Os bytes ilegíveis ficam guardados à parte antes da troca.
        ListItem(
            "Restaurar da nuvem",
            supporting = "Com as 12 palavras do código",
            onClick = onCloud,
            icon = { KIcon(IconName.Cloud) },
            trailing = { KIcon(IconName.ChevronRight) },
        )
        if (onQuarantine != null) {
            ListItem(
                QUARANTINE_NAME,
                supporting = "O cofre que o app guardou antes de ser trocado",
                onClick = onQuarantine,
                icon = { KIcon(IconName.History) },
                trailing = { KIcon(IconName.ChevronRight) },
            )
        }
        ImportKind.entries.filter { !recovering || it == ImportKind.Klefki }.forEach { kind ->
            ListItem(
                kind.label,
                supporting = kind.supporting(),
                onClick = { onChoose(kind) },
                icon = { KIcon(kind.icon()) },
                trailing = { KIcon(IconName.ChevronRight) },
            )
        }
    }
}

// A senha vive só neste diálogo: ao fechar ou ao trocar de passo ela some junto com ele.
@Composable
private fun PasswordDialog(step: ImportUi.Password, onCancel: () -> Unit, onOpen: suspend (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Dialog(
        "Senha do backup",
        onDismiss = onCancel,
        actions = {
            Button("Cancelar", onCancel, tone = ButtonTone.Ghost)
            Button(
                "Abrir",
                {
                    busy = true
                    scope.launch {
                        onOpen(password)
                        busy = false
                    }
                },
                state = when {
                    busy -> ButtonState.Loading
                    password.isEmpty() -> ButtonState.Disabled
                    else -> ButtonState.Rest
                },
            )
        },
    ) {
        BasicText(step.file.name, style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
        TextField(
            password, { password = it }, "Senha",
            state = if (step.wrong && !busy) TextFieldState.Error else TextFieldState.Rest,
            variant = TextFieldVariant.Password,
            helper = if (step.wrong && !busy) WRONG_PASSWORD else "A mesma usada ao exportar",
        )
    }
}

@Composable
private fun ColumnScope.PasteBody(step: ImportUi.Paste, onPreview: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
    ) {
        TextField(
            text, { text = it }, "Links",
            state = if (step.error != null) TextFieldState.Error else TextFieldState.Rest,
            placeholder = "otpauth://totp/…",
            helper = step.error ?: "Um link por linha",
            variant = TextFieldVariant.Links,
            minLines = 6,
        )
    }
    BottomActionBar {
        Button("Ver prévia", { onPreview(text) }, width = ButtonWidth.Full, state = if (text.isBlank()) ButtonState.Disabled else ButtonState.Rest)
    }
}

private const val MAY_BE_INTACT = "Não foi possível ler as contas deste aparelho agora, mas elas podem estar intactas. Tente de novo na tela de bloqueio antes. Restaurar este backup as substitui; uma cópia das atuais fica guardada no aparelho."

private fun ignoredLabel(count: Int) = if (count == 1) "1 ignorada" else "$count ignoradas"

private const val KEEP_IGNORED = "Mantenha as ignoradas no app de origem."

@Composable
private fun SkippedHeader(count: Int) {
    SectionLabel(ignoredLabel(count))
    BasicText(KEEP_IGNORED, Modifier.padding(horizontal = KlefkiSpacing.s4), style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
}

private fun ImportUi.Preview.header() = when (kind) {
    ImportKind.Google -> "${accountsLabel(rows.size)} no QR"
    ImportKind.OtpAuth -> "${accountsLabel(rows.size)} na lista"
    else -> "${accountsLabel(rows.size)} no arquivo"
}

@Composable
private fun ColumnScope.PreviewBody(step: ImportUi.Preview, onToggle: (Int) -> Unit, onImport: () -> Unit) {
    step.error?.let {
        Box(Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2)) { Banner(it, tone = BannerTone.Danger) }
    }
    Column(Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s3)) {
        BasicText(step.header(), style = KlefkiType.md.copy(color = KlefkiColors.ink, fontWeight = FontWeight.SemiBold))
        if (step.duplicates > 0) {
            val verb = if (step.duplicates == 1) "já existe e fica" else "já existem e ficam"
            BasicText("${step.duplicates} $verb de fora", style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
        }
    }
    LazyColumn(Modifier.weight(1f)) {
        itemsIndexed(step.rows) { i, row ->
            val p = row.account
            val name = p.displayName
            val detail = p.label.takeIf { p.issuer.isNotBlank() && it.isNotBlank() }
            ListItem(
                name,
                supporting = if (row.duplicate) listOfNotNull(detail, "já existe").joinToString(" · ") else detail,
                onClick = if (row.duplicate) null else ({ onToggle(i) }),
                icon = { ServiceIcon(p.issuer.ifBlank { p.label }) },
                trailing = { Checkbox(row.selected, onCheckedChange = null) },
            )
        }
        if (step.skipped.isNotEmpty()) {
            item { Column { SkippedHeader(step.skipped.size) } }
            items(step.skipped) { ListItem(it.label, supporting = it.reason) }
        }
    }
    BottomActionBar {
        Button(
            "Importar ${accountsLabel(step.selectedCount)}",
            onImport,
            width = ButtonWidth.Full,
            state = if (step.selectedCount > 0) ButtonState.Rest else ButtonState.Disabled,
            icon = IconName.Upload,
        )
    }
}

@Composable
private fun ColumnScope.ImportingBody(step: ImportUi.Importing, onCancel: () -> Unit) {
    Column(
        Modifier.weight(1f).padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3, Alignment.CenterVertically),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            BasicText("Importando contas", style = KlefkiType.sm.copy(color = KlefkiColors.ink))
            BasicText("${step.done} de ${step.total}", style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
        }
        ProgressBar(step.done.toFloat() / step.total)
        BasicText("Salvando ${step.current}", style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
    }
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s4),
        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
    ) {
        Button("Importando", {}, width = ButtonWidth.Full, state = ButtonState.Loading)
        Button("Cancelar", onCancel, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
    }
}

@Composable
private fun ColumnScope.DoneBody(done: ImportUi.Done, onSeeAccounts: () -> Unit) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Column(
            Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
            verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s5),
        ) {
            Banner("Importação concluída", tone = BannerTone.Ok)
            KeyValueCard(
                buildList {
                    add("Origem" to done.kind.label)
                    add("Importadas" to done.imported.toString())
                    if (done.ignored > 0) add("Já existiam" to done.ignored.toString())
                    done.fileName?.let { add("Arquivo" to it) }
                },
            )
        }
        if (done.skipped.isNotEmpty()) {
            SkippedHeader(done.skipped.size)
            done.skipped.forEach { ListItem(it.label, supporting = it.reason) }
        }
    }
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s4)) {
        Button("Ver contas", onSeeAccounts, width = ButtonWidth.Full)
    }
}

@Composable
private fun ColumnScope.InvalidBody(invalid: ImportUi.Invalid, onAnother: () -> Unit, onCancel: () -> Unit) {
    Column(
        Modifier.weight(1f).padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s5),
    ) {
        Banner(invalid.message, tone = BannerTone.Danger)
        invalid.file?.let { KeyValueCard(listOf("Arquivo" to it.name, "Tamanho" to formatSize(it.bytes.size))) }
    }
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s4),
        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3),
    ) {
        Button("Escolher outro arquivo", onAnother, width = ButtonWidth.Full, icon = IconName.FileUp)
        Button("Cancelar", onCancel, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
    }
}
