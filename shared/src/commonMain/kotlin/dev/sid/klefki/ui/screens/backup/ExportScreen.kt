package dev.sid.klefki.ui.screens.backup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.IconButton
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.ProgressBar
import dev.sid.klefki.ui.components.ProgressTone
import dev.sid.klefki.ui.components.TextField
import dev.sid.klefki.ui.components.TextFieldState
import dev.sid.klefki.ui.components.TextFieldVariant
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.components.accountsLabel
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// Exportar backup (frames 6.2 e 6.4). As senhas moram só nesta composição: saem do ar ao salvar, ao sair da tela e no bloqueio.
@Composable
fun ExportScreen(app: AppState) {
    val state = remember { ExportState(app) }
    val ui by state.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val saved = ui as? ExportUi.Saved
    LaunchedEffect(saved) {
        if (saved != null) {
            password = ""
            confirm = ""
        }
    }
    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        TopBar("Exportar backup", onBack = { app.pop() })
        if (saved != null) {
            SavedBody(saved, onDone = { app.pop() })
        } else {
            Form(
                state, ui, password, confirm,
                onPassword = { password = it },
                onConfirm = { confirm = it },
                onExport = { job = scope.launch { state.export(password) } },
                onCancel = { job?.cancel() },
            )
        }
    }
}

@Composable
private fun ColumnScope.Form(
    state: ExportState,
    ui: ExportUi,
    password: String,
    confirm: String,
    onPassword: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onExport: () -> Unit,
    onCancel: () -> Unit,
) {
    val saving = ui == ExportUi.Saving
    val error = (ui as? ExportUi.Form)?.error
    val check = checkPasswords(password, confirm)
    var showPassword by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    val fieldState = if (saving) TextFieldState.Disabled else TextFieldState.Rest
    Column(
        Modifier
            .weight(1f)
            .verticalScroll(rememberScrollState())
            .padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s5),
    ) {
        if (error != null) {
            Banner(error, tone = BannerTone.Danger)
        } else {
            Banner("Sem a senha, o backup não abre. Não há como recuperá-la.", tone = BannerTone.Info)
        }
        Column(verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s3)) {
            TextField(
                password, onPassword, "Senha",
                state = fieldState,
                variant = TextFieldVariant.Password,
                imeAction = ImeAction.Next,
                masked = !showPassword,
                helper = "12 caracteres ou mais",
                action = if (saving) null else ({ EyeButton(showPassword) { showPassword = !showPassword } }),
            )
            Column(verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
                ProgressBar(check.progress, tone = if (check.strong) ProgressTone.Ok else if (check.trivial) ProgressTone.Danger else ProgressTone.Neutral)
                BasicText(check.hint, style = KlefkiType.xs.copy(color = if (check.strong) KlefkiColors.ok else if (check.trivial) KlefkiColors.danger else KlefkiColors.inkDim))
            }
        }
        val mismatch = check.mismatch && !saving
        TextField(
            confirm, onConfirm, "Confirmar senha",
            state = if (saving) TextFieldState.Disabled else if (mismatch) TextFieldState.Error else TextFieldState.Rest,
            variant = TextFieldVariant.Password,
            onDone = { if (check.canExport && state.canExport && !saving) onExport() },
            masked = !showConfirm,
            helper = if (mismatch) "As senhas não conferem. Repita a mesma senha." else "Repita a senha",
            action = if (saving) null else ({ EyeButton(showConfirm) { showConfirm = !showConfirm } }),
        )
    }
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s4),
        verticalArrangement = Arrangement.spacedBy(if (saving) KlefkiSpacing.s4 else KlefkiSpacing.s3),
    ) {
        if (saving) {
            Column(verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2)) {
                BasicText("Cifrando contas", style = KlefkiType.sm.copy(color = KlefkiColors.ink))
                ProgressBar(null)
            }
            Button("Exportando", {}, width = ButtonWidth.Full, state = ButtonState.Loading)
            Button("Cancelar", onCancel, tone = ButtonTone.Ghost, width = ButtonWidth.Full)
        } else {
            BasicText(
                "Será salvo como ${state.fileName}",
                Modifier.fillMaxWidth(),
                style = KlefkiType.xs.copy(color = KlefkiColors.inkFaint, textAlign = TextAlign.Center),
            )
            Button(
                if (error != null) "Tentar de novo" else "Exportar ${accountsLabel(state.accounts)}",
                onExport,
                width = ButtonWidth.Full,
                state = if (check.canExport && state.canExport) ButtonState.Rest else ButtonState.Disabled,
                icon = if (error != null) IconName.Refresh else IconName.Download,
            )
        }
    }
}

@Composable
private fun EyeButton(shown: Boolean, onToggle: () -> Unit) =
    IconButton(if (shown) IconName.EyeOff else IconName.Eye, if (shown) "Ocultar senha" else "Mostrar senha", onToggle)

@Composable
private fun ColumnScope.SavedBody(saved: ExportUi.Saved, onDone: () -> Unit) {
    Column(
        Modifier.weight(1f).padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
        verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s5),
    ) {
        Banner("Backup salvo", tone = BannerTone.Ok)
        KeyValueCard(
            listOf(
                "Arquivo" to saved.fileName,
                "Contas" to saved.accounts.toString(),
                "Cifra" to "AES-256",
                "Tamanho" to formatSize(saved.bytes),
            ),
        )
        BasicText("Guarde a senha fora do app. Sem ela este arquivo não abre.", style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
    }
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, bottom = KlefkiSpacing.s4)) {
        Button("Concluir", onDone, width = ButtonWidth.Full)
    }
}
