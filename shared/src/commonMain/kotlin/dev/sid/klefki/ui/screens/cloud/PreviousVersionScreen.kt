package dev.sid.klefki.ui.screens.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import dev.sid.klefki.cloud.VersionInfo
import dev.sid.klefki.cloud.previousVersion
import dev.sid.klefki.model.Account
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.BottomActionBar
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.ListItem
import dev.sid.klefki.ui.components.ProgressBar
import dev.sid.klefki.ui.components.SectionLabel
import dev.sid.klefki.ui.components.ServiceIcon
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.components.accountsLabel
import dev.sid.klefki.ui.screens.account.displayName
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private sealed interface Opened {
    /** [info] é null até a lista de versões responder. */
    data class Opening(val info: VersionInfo?) : Opened
    data object Failed : Opened

    /** A nuvem não guarda nenhuma versão anterior à atual. */
    data object None : Opened
    data class Found(val info: VersionInfo, val accounts: List<Account>) : Opened
}

// Versão anterior (frames 6.15 e 6.18): a nuvem guarda só a última versão e a anterior. Baixa e decifra a anterior,
// mostra a data e as contas dela (a contagem nunca vai ao servidor) e "Restaurar esta versão" traz de volta o que sumiu
// sem apagar o que nasceu depois. Se não abrir, a nuvem atual não muda.
@Composable
fun PreviousVersionScreen(app: AppState) {
    val state = app.cloudUi
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var restoring by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val opened by produceState<Opened>(Opened.Opening(null), attempt) {
        value = Opened.Opening(null)
        value = try {
            val current = app.repo.vault.value.cloud?.lastVersion ?: 0
            val info = previousVersion(app.cloud.versions(), current)
            if (info == null) {
                Opened.None
            } else {
                value = Opened.Opening(info)
                Opened.Found(info, app.cloud.openVersion(info.version).accounts)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Opened.Failed
        }
    }

    fun restore(info: VersionInfo) {
        if (restoring) return
        scope.launch {
            restoring = true
            failure = null
            val before = app.repo.vault.value.accounts
            try {
                app.cloud.restoreVersion(info.version)
                state.notice.value = state.previousRestoredText(state.returnedCount(before, app.repo.vault.value.accounts))
                app.popTo(Route.Cloud)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = "Não foi possível restaurar a versão. ${state.reason(e)}"
            } finally {
                restoring = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        TopBar("Versão anterior", onBack = { if (!restoring) app.pop() })
        val shown = opened
        if (shown is Opened.Opening || restoring) ProgressBar(null, Modifier.padding(horizontal = KlefkiSpacing.s4))
        val info = when (shown) {
            is Opened.Opening -> shown.info
            is Opened.Found -> shown.info
            Opened.Failed, Opened.None -> null
        }
        Column(Modifier.weight(1f)) {
            if (shown == Opened.Failed) {
                Box(Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2)) {
                    Banner("Não foi possível abrir a versão anterior. A nuvem atual continua igual.", tone = BannerTone.Danger)
                }
            }
            failure?.let {
                Box(Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2)) { Banner(it, tone = BannerTone.Danger) }
            }
            LazyColumn(Modifier.weight(1f)) {
                if (info != null) {
                    item {
                        BasicText(
                            state.previousIntro(info.createdAt),
                            Modifier.padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2),
                            style = KlefkiType.sm.copy(color = KlefkiColors.inkDim),
                        )
                    }
                }
                when (shown) {
                    is Opened.Found -> {
                        item { SectionLabel("${accountsLabel(shown.accounts.size)} nesta versão") }
                        items(shown.accounts, key = { it.id }) { a ->
                            ListItem(
                                a.displayName,
                                supporting = a.label.takeIf { a.issuer.isNotBlank() && it.isNotBlank() },
                                icon = { ServiceIcon(a.issuer.ifBlank { a.label }) },
                            )
                        }
                    }
                    is Opened.Opening -> item {
                        BasicText(
                            "Abrindo a versão anterior…",
                            Modifier.fillMaxWidth().padding(top = KlefkiSpacing.s6),
                            style = KlefkiType.sm.copy(color = KlefkiColors.inkDim, textAlign = TextAlign.Center),
                        )
                    }
                    Opened.None -> item {
                        BasicText(
                            "Ainda não há versão anterior. Ela aparece depois do próximo envio.",
                            Modifier.fillMaxWidth().padding(top = KlefkiSpacing.s6),
                            style = KlefkiType.sm.copy(color = KlefkiColors.inkDim, textAlign = TextAlign.Center),
                        )
                    }
                    Opened.Failed -> Unit
                }
            }
        }
        BottomActionBar {
            when (shown) {
                is Opened.Found -> Button(
                    if (restoring) "Restaurando" else "Restaurar esta versão",
                    { restore(shown.info) },
                    width = ButtonWidth.Full,
                    state = if (restoring) ButtonState.Loading else ButtonState.Rest,
                    icon = IconName.History,
                )
                is Opened.Opening, Opened.None -> Button("Restaurar esta versão", {}, width = ButtonWidth.Full, state = ButtonState.Disabled, icon = IconName.History)
                Opened.Failed -> Button("Tentar de novo", { attempt++ }, width = ButtonWidth.Full, icon = IconName.Refresh)
            }
        }
    }
}
