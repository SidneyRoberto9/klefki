package dev.sid.klefki.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import dev.sid.klefki.model.CLIPBOARD_CLEAR_OPTIONS
import dev.sid.klefki.model.LOCK_AFTER_OPTIONS
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.BottomSheet
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ListItemValue
import dev.sid.klefki.ui.components.Radio
import dev.sid.klefki.ui.components.SectionLabel
import dev.sid.klefki.ui.components.Switch
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.components.accountsLabel
import dev.sid.klefki.ui.screens.cloud.rememberMinuteTick
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.launch

private enum class Choice { LockAfter, ClipboardClear }

private const val SAVE_FAILED = "Não foi possível salvar o ajuste."

// Ajustes (frames 6.1 e 6.6): segurança, nuvem, extensão, códigos, backup e sobre. As duas escolhas de tempo abrem uma folha com um Radio por opção.
// A linha do relógio só existe quando o aparelho sabe a hora de rede,
// e só leva ao detalhe quando está fora de sincronia (o frame 6.6 só tem esse estado).
@Composable
fun SettingsScreen(app: AppState) {
    val state = app.settings
    val vault by app.repo.vault.collectAsState()
    val clock by state.clockReading.collectAsState()
    val cloudStatus by app.cloud.status.collectAsState()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var choice by remember { mutableStateOf<Choice?>(null) }
    var failed by remember { mutableStateOf(false) }
    val save = { change: suspend () -> Boolean -> scope.launch { failed = !change() }; Unit }
    LaunchedEffect(Unit) { state.refreshClock() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
            TopBar("Ajustes", onBack = { app.pop() }, scrolled = scroll.value > 0)
            Column(Modifier.weight(1f).verticalScroll(scroll).navigationBarsPadding().padding(bottom = KlefkiSpacing.s4)) {
                if (failed) Banner(SAVE_FAILED, Modifier.padding(horizontal = KlefkiSpacing.s4), tone = BannerTone.Danger)
                SectionLabel("segurança")
                ListItem(
                    "Bloquear após",
                    onClick = { choice = Choice.LockAfter },
                    icon = { KIcon(IconName.Lock) },
                    trailing = { ListItemValue(durationLabel(vault.settings.lockAfterSeconds), KlefkiColors.ink) },
                )
                ListItem(
                    "Bloquear capturas de tela",
                    onClick = { save { state.setBlockScreenshots(!vault.settings.blockScreenshots) } },
                    icon = { KIcon(IconName.CameraOff) },
                    trailing = { Switch(vault.settings.blockScreenshots, onCheckedChange = null) },
                )
                SectionLabel("nuvem")
                val tick = rememberMinuteTick()
                val line = remember(vault.cloud, cloudStatus, tick) { app.cloudUi.settingsLine(vault.cloud, cloudStatus) }
                ListItem(
                    "Nuvem",
                    supporting = line,
                    onClick = { app.push(Route.Cloud) },
                    icon = { KIcon(if (vault.cloud?.enabled == true) IconName.Cloud else IconName.CloudOff) },
                    trailing = { KIcon(IconName.ChevronRight) },
                )
                SectionLabel("extensão do navegador")
                ListItem(
                    "Computadores pareados",
                    supporting = app.computers.summary(vault.computers),
                    onClick = { app.push(Route.PairedComputers) },
                    icon = { KIcon(IconName.Laptop) },
                    trailing = { KIcon(IconName.ChevronRight) },
                )
                SectionLabel("códigos")
                ListItem(
                    "Limpar área de transferência",
                    supporting = "Só com o app aberto",
                    onClick = { choice = Choice.ClipboardClear },
                    icon = { KIcon(IconName.Paste) },
                    trailing = { ListItemValue(durationLabel(vault.settings.clipboardClearSeconds), KlefkiColors.ink) },
                )
                clock?.let { reading ->
                    val row = clockRow(reading.offset)
                    ListItem(
                        "Sincronia do relógio",
                        supporting = row.supporting,
                        onClick = if (row.warn) ({ app.push(Route.ClockSync) }) else null,
                        icon = { KIcon(IconName.Clock) },
                        trailing = { ListItemValue(row.value, if (row.warn) KlefkiColors.warn else KlefkiColors.ok) },
                    )
                }
                ListItem(
                    "Lixeira",
                    supporting = if (vault.trash.isEmpty()) "Vazia" else accountsLabel(vault.trash.size),
                    onClick = { app.push(Route.Trash) },
                    icon = { KIcon(IconName.Trash) },
                    trailing = { KIcon(IconName.ChevronRight) },
                )
                SectionLabel("backup")
                ListItem(
                    "Exportar backup",
                    supporting = state.lastBackup(vault.settings),
                    onClick = { app.push(Route.ExportBackup) },
                    icon = { KIcon(IconName.Download) },
                    trailing = { KIcon(IconName.ChevronRight) },
                )
                ListItem(
                    "Importar backup",
                    onClick = { app.push(Route.Import) },
                    icon = { KIcon(IconName.FileUp) },
                    trailing = { KIcon(IconName.ChevronRight) },
                )
                SectionLabel("sobre")
                ListItem("Versão", icon = { KIcon(IconName.Info) }, trailing = { ListItemValue(state.appVersion, KlefkiColors.ink) })
                // Só o tipo e onde falhou, nunca a mensagem: ajuda a descrever um problema sem expor nada do cofre.
                val failures by app.diagnostics.recent.collectAsState()
                if (failures.isNotEmpty()) {
                    ListItem(
                        "Falhas recentes",
                        supporting = failures.take(FAILURES_SHOWN).joinToString("\n") { state.failureLine(it) },
                        supportingMaxLines = FAILURES_SHOWN,
                        icon = { KIcon(IconName.Info) },
                    )
                }
            }
        }
        when (choice) {
            Choice.LockAfter -> TimeSheet(
                "Bloquear após",
                "Tempo fora do app até pedir a digital",
                LOCK_AFTER_OPTIONS,
                vault.settings.lockAfterSeconds,
                onDismiss = { choice = null },
            ) { seconds ->
                choice = null
                save { state.setLockAfterSeconds(seconds) }
            }
            Choice.ClipboardClear -> TimeSheet(
                "Limpar área de transferência",
                null,
                CLIPBOARD_CLEAR_OPTIONS,
                vault.settings.clipboardClearSeconds,
                onDismiss = { choice = null },
            ) { seconds ->
                choice = null
                save { state.setClipboardClearSeconds(seconds) }
            }
            null -> Unit
        }
    }
}

private const val FAILURES_SHOWN = 5

@Composable
private fun TimeSheet(title: String, subtitle: String?, options: List<Int>, selected: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    BottomSheet(
        title,
        onDismiss,
        header = {
            Column(Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s2)) {
                BasicText(title, style = KlefkiType.lg.copy(color = KlefkiColors.ink))
                if (subtitle != null) BasicText(subtitle, Modifier.padding(top = KlefkiSpacing.s1), style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
            }
        },
    ) {
        options.forEach { seconds ->
            ListItem(durationLabel(seconds), onClick = { onPick(seconds) }, trailing = { Radio(seconds == selected, onClick = null) })
        }
    }
}
