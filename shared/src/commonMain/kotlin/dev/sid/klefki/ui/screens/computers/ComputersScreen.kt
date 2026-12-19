package dev.sid.klefki.ui.screens.computers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import dev.sid.klefki.model.Computer
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.BottomActionBar
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.EmptyState
import dev.sid.klefki.ui.components.IconButton
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.Snackbar
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val REMOVE_FAILED = "Não foi possível remover o computador."
private const val NOTICE_MILLIS = 3_000L

// Computadores pareados (frames 6.7 e 6.10): o mais novo no topo, remover pede confirmação, e o recado do
// pareamento ("Notebook · Chrome pareado") aparece acima da barra de baixo. Sem nenhum, o estado vazio leva a parear.
@Composable
fun ComputersScreen(app: AppState) {
    val state = app.computers
    val computers = state.listed(app.repo.vault.collectAsState().value.computers).sortedByDescending { it.pairedAt }
    val notice by state.notice.collectAsState()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf<Computer?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MILLIS)
            state.notice.value = null
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
            TopBar("Computadores pareados", onBack = { app.pop() }, scrolled = scroll.value > 0)
            if (failed) Banner(REMOVE_FAILED, Modifier.padding(horizontal = KlefkiSpacing.s4), tone = BannerTone.Danger)
            Box(Modifier.weight(1f)) {
                if (computers.isEmpty()) {
                    EmptyState(
                        "Nenhum computador",
                        "Instale a extensão Klefki no navegador e leia o QR dela.",
                        Modifier.align(Alignment.Center),
                        action = { Button("Parear computador", { app.push(Route.PairComputer) }) },
                    )
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                        BasicText(
                            buildAnnotatedString {
                                append("A extensão do navegador pede o código; o ")
                                withStyle(SpanStyle(color = KlefkiColors.ink)) { append("Klefki") }
                                append(" envia quando você abre o app.")
                            },
                            Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
                            style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
                        )
                        computers.forEach { c ->
                            ListItem(
                                c.name,
                                supporting = state.details(c),
                                supportingMaxLines = 3,
                                titleMaxLines = 3,
                                icon = { KIcon(IconName.Laptop) },
                                trailing = { IconButton(IconName.Unlink, "Remover ${c.name}", { removing = c }) },
                            )
                        }
                    }
                }
                notice?.let { Snackbar(it, Modifier.align(Alignment.BottomCenter).padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s4)) }
            }
            if (computers.isNotEmpty()) {
                BottomActionBar {
                    Button("Parear computador", { app.push(Route.PairComputer) }, width = ButtonWidth.Full, icon = IconName.Link)
                }
            }
        }
        removing?.let { c ->
            Dialog(
                "Remover ${c.name}?",
                onDismiss = { removing = null },
                actions = {
                    Button("Cancelar", { removing = null }, tone = ButtonTone.Ghost)
                    Button(
                        "Remover",
                        {
                            removing = null
                            scope.launch {
                                failed = try {
                                    state.remove(c.channel)
                                    false
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    true
                                }
                            }
                        },
                        tone = ButtonTone.Danger,
                    )
                },
            ) {
                BasicText("Ele deixa de pedir códigos. Para usar de novo, pareie outra vez.", style = KlefkiType.md.copy(color = KlefkiColors.inkDim))
            }
        }
    }
}
