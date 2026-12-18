package dev.sid.klefki.ui.screens.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import dev.sid.klefki.cloud.CloudStatus
import dev.sid.klefki.cloud.DELETE_FAILED
import dev.sid.klefki.cloud.previousVersion
import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.Dialog
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.KIcon
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ListItemState
import dev.sid.klefki.ui.components.ListItemValue
import dev.sid.klefki.ui.components.SectionLabel
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class Ask { Regenerate, Disable }

private sealed interface Previous {
    data object None : Previous
    data object Loading : Previous
    data object NoConnection : Previous
    data class Found(val text: String) : Previous
}

// Ajustes › Nuvem (frames 6.11 e 6.14): desligada explica e oferece "Ativar nuvem"; ligada mostra o status, o código de
// recuperação, a versão anterior e "Desativar nuvem". [onPrevious] abre a tela da versão anterior.
@Composable
fun CloudScreen(app: AppState, onPrevious: () -> Unit = {}) {
    val vault by app.repo.vault.collectAsState()
    val cloud = vault.cloud
    if (cloud?.enabled == true) On(app, cloud, onPrevious) else Off(app)
}

@Composable
private fun Off(app: AppState) {
    val notice by app.cloudUi.notice.collectAsState()
    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        TopBar("Nuvem", onBack = { app.pop() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Column(
                Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s2),
            ) {
                BasicText("Cópia do cofre, cifrada", Modifier.semantics { heading() }, style = KlefkiType.lg.copy(color = KlefkiColors.ink))
                BasicText(
                    "O Klefki cifra o cofre neste celular e envia uma cópia ao servidor depois de cada mudança. " +
                        "O servidor guarda só texto embaralhado: não vê contas, nomes nem quantas são.",
                    style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
                )
            }
            ListItem(
                "Só as 12 palavras abrem",
                supporting = "Você guarda o código; sem ele ninguém lê a cópia, nem você",
                icon = { KIcon(IconName.Key) },
            )
            ListItem("Um passo atrás", supporting = "A versão anterior fica guardada, se algo sumir", icon = { KIcon(IconName.History) })
            ListItem("Celular novo", supporting = "Restaure tudo digitando as 12 palavras", icon = { KIcon(IconName.Smartphone) })
        }
        Notice(notice) { app.cloudUi.notice.value = null }
        Footer {
            BasicText(
                "Servidor: ${app.cloudUi.server}",
                Modifier.fillMaxWidth(),
                style = KlefkiType.xs.copy(color = KlefkiColors.inkFaint, textAlign = TextAlign.Center),
            )
            Button("Ativar nuvem", { app.push(Route.CloudActivate) }, width = ButtonWidth.Full, icon = IconName.Cloud)
        }
    }
}

@Composable
private fun On(app: AppState, cloud: CloudConfig, onPrevious: () -> Unit) {
    val state = app.cloudUi
    val scope = rememberCoroutineScope()
    val status by app.cloud.status.collectAsState()
    val vaultGone by app.cloud.vaultGone.collectAsState()
    val notice by state.notice.collectAsState()
    var ask by remember { mutableStateOf<Ask?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmRecreate by remember { mutableStateOf(false) }
    val regenerating by app.regeneratingCode.collectAsState()
    val tick = rememberMinuteTick()
    val row = remember(cloud, status, tick) { state.statusRow(cloud, status) }
    // O aviso de falha de uma ação (criar de novo, gerar código) sai quando um envio dá certo depois.
    LaunchedEffect(row.ok) { if (row.ok) failure = null }
    val offline = status is CloudStatus.Offline
    val previous by produceState<Previous>(Previous.Loading, cloud.lastVersion, offline) {
        value = when {
            cloud.lastVersion < 2 -> Previous.None
            offline -> Previous.NoConnection
            else -> try {
                previousVersion(app.cloud.versions(), cloud.lastVersion)
                    ?.let { Previous.Found(state.previousText(it.createdAt)) } ?: Previous.None
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Previous.NoConnection
            }
        }
    }

    Box(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        Column(Modifier.fillMaxSize()) {
            TopBar("Nuvem", onBack = { app.pop() })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                // O apagamento do cofre antigo falhou (depois de "Gerar código novo"); o app tenta de novo depois de cada envio. Apagando, não há aviso.
                val shown = failure ?: "$DELETE_FAILED Até lá, as palavras antigas ainda abrem a cópia antiga."
                    .takeIf { cloud.lastError == DELETE_FAILED }
                if (shown != null) Banner(shown, Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2), tone = BannerTone.Danger)
                SectionLabel("status")
                ListItem(
                    row.title,
                    supporting = row.supporting,
                    icon = { KIcon(IconName.Cloud) },
                    trailing = { ListItemValue("ativa", if (row.ok) KlefkiColors.ok else KlefkiColors.inkDim) },
                )
                if (vaultGone) {
                    Button(
                        "Criar de novo com este código",
                        { if (!busy) confirmRecreate = true },
                        Modifier.padding(horizontal = KlefkiSpacing.s4, vertical = KlefkiSpacing.s2),
                        tone = ButtonTone.Secondary,
                        state = if (busy) ButtonState.Loading else ButtonState.Rest,
                        width = ButtonWidth.Full,
                        icon = IconName.Cloud,
                    )
                }
                SectionLabel("código")
                ListItem(
                    "Ver código de recuperação",
                    supporting = "Pede a digital antes de mostrar",
                    onClick = { app.push(Route.CloudCode) },
                    state = if (regenerating) ListItemState.Disabled else ListItemState.Rest,
                    icon = { KIcon(IconName.Key) },
                    trailing = { KIcon(IconName.ChevronRight) },
                )
                ListItem(
                    "Gerar código novo",
                    supporting = if (regenerating) "Gerando o código novo…" else "Para um código que vazou. Apaga o cofre antigo do servidor",
                    onClick = { ask = Ask.Regenerate },
                    state = if (regenerating) ListItemState.Disabled else ListItemState.Rest,
                    icon = { KIcon(IconName.Refresh) },
                    trailing = { KIcon(IconName.ChevronRight) },
                )
                SectionLabel("histórico")
                val found = previous as? Previous.Found
                ListItem(
                    "Versão anterior",
                    supporting = when (val p = previous) {
                        is Previous.Found -> p.text
                        Previous.None -> "Ainda não há: aparece depois do próximo envio"
                        Previous.Loading -> "Procurando…"
                        Previous.NoConnection -> "Precisa de conexão"
                    },
                    onClick = if (found != null) onPrevious else null,
                    state = if (found != null) ListItemState.Rest else ListItemState.Disabled,
                    icon = { KIcon(IconName.History) },
                    trailing = if (found != null) ({ KIcon(IconName.ChevronRight) }) else null,
                )
            }
            Notice(notice) { state.notice.value = null }
            ListItem(
                "Desativar nuvem",
                Modifier.navigationBarsPadding(),
                supporting = "Para de enviar. O cofre fica no servidor",
                onClick = { ask = Ask.Disable },
                icon = { KIcon(IconName.CloudOff) },
            )
        }
        if (confirmRecreate) {
            RecreateDialog(
                onConfirm = {
                    confirmRecreate = false
                    scope.launch {
                        busy = true
                        failure = null
                        try {
                            if (!app.confirmCloudAction("Criar a nuvem de novo", "Confirme que é você para criar a nuvem de novo.")) return@launch
                            app.cloud.recreate()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failure = "Não foi possível criar a nuvem de novo. ${state.reason(e)}"
                        } finally {
                            busy = false
                        }
                    }
                },
                onDismiss = { confirmRecreate = false },
            )
        }
        when (ask) {
            Ask.Regenerate -> Dialog(
                "Gerar código novo?",
                onDismiss = { ask = null },
                actions = {
                    Button("Cancelar", { ask = null }, tone = ButtonTone.Ghost)
                    Button(
                        "Gerar novo",
                        {
                            ask = null
                            failure = null
                            app.regenerateCloudCode { e ->
                                failure = "Não foi possível gerar o código novo. ${state.reason(e)} O código antigo continua valendo."
                            }
                        },
                        tone = ButtonTone.Danger,
                    )
                },
            ) {
                BasicText(
                    "Um cofre novo é criado com 12 palavras novas e o atual é apagado do servidor. As palavras antigas param de funcionar.",
                    style = KlefkiType.md.copy(color = KlefkiColors.inkDim),
                )
            }
            Ask.Disable -> Dialog(
                "Desativar a nuvem?",
                onDismiss = { ask = null },
                actions = {
                    Button("Cancelar", { ask = null }, tone = ButtonTone.Ghost)
                    Button(
                        "Desativar",
                        {
                            ask = null
                            scope.launch {
                                failure = null
                                try {
                                    if (!app.confirmCloudAction("Desativar nuvem", "Confirme que é você para desativar a nuvem.")) return@launch
                                    app.cloud.disable()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    failure = "Não foi possível desativar a nuvem. Tente de novo."
                                }
                            }
                        },
                    )
                },
            ) {
                BasicText(
                    "O Klefki para de enviar. O cofre fica no servidor e as 12 palavras continuam valendo: ativar de novo volta a usar o mesmo código.",
                    style = KlefkiType.md.copy(color = KlefkiColors.inkDim),
                )
            }
            null -> Unit
        }
    }
}
