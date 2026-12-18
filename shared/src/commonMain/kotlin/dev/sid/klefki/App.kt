package dev.sid.klefki

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.screens.account.AccountActionsSheet
import dev.sid.klefki.ui.screens.account.EditAccountScreen
import dev.sid.klefki.ui.screens.account.ReorderScreen
import dev.sid.klefki.ui.screens.account.ShowSecretScreen
import dev.sid.klefki.ui.screens.add.AddChoiceSheet
import dev.sid.klefki.ui.screens.add.EnterKeyScreen
import dev.sid.klefki.ui.screens.add.ScanQrScreen
import dev.sid.klefki.ui.screens.backup.ExportScreen
import dev.sid.klefki.ui.screens.backup.ImportScreen
import dev.sid.klefki.ui.screens.cloud.ActivateCloudScreen
import dev.sid.klefki.ui.screens.cloud.CloudScreen
import dev.sid.klefki.ui.screens.cloud.PreviousVersionScreen
import dev.sid.klefki.ui.screens.cloud.RecoveryCodeScreen
import dev.sid.klefki.ui.screens.cloud.RestoreCloudScreen
import dev.sid.klefki.ui.screens.codes.CodesScreen
import dev.sid.klefki.ui.screens.computers.ComputersScreen
import dev.sid.klefki.ui.screens.computers.PairScreen
import dev.sid.klefki.ui.screens.groups.CreateGroupScreen
import dev.sid.klefki.ui.screens.groups.GroupActionsSheet
import dev.sid.klefki.ui.screens.lock.LockScreen
import dev.sid.klefki.ui.screens.request.RequestSheet
import dev.sid.klefki.ui.screens.settings.ClockSyncScreen
import dev.sid.klefki.ui.screens.settings.SettingsScreen
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion
import dev.sid.klefki.ui.theme.rememberEnter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Clock
import kotlin.time.TimeSource

const val APP_NAME = "Klefki"

private val MAX_CONTENT_WIDTH = 560.dp

/**
 * [windowFocused]: a casca da plataforma avisa quando a janela ganha ou perde o foco (limpeza da área de
 * transferência). [visible]: a Activity está pelo menos STARTED (o relógio dos códigos só anda assim). [reduceMotion]: "Remover animações" do sistema.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun App(
    platform: Platform,
    windowFocused: StateFlow<Boolean> = MutableStateFlow(true),
    visible: StateFlow<Boolean> = MutableStateFlow(true),
    reduceMotion: Boolean = false,
    // Relógio do "bloquear após"; sem padrão de propósito: cada casca de plataforma escolhe o que conta o aparelho em suspensão
    // (no Android, elapsedRealtime). Monotonic deixaria o prazo parado com o aparelho dormindo.
    timeSource: TimeSource,
) {
    CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
        KlefkiTheme {
            val scope = rememberCoroutineScope()
            val app = remember {
                val millis = { Clock.System.now().toEpochMilliseconds() }
                AppState(platform, { millis() / 1_000 }, scope, windowFocused, visible, millis, timeSource = timeSource)
            }
            AppRoutes(app)
        }
    }
}

// A tela de cada rota: o topo da pilha. Voltar desempilha.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AppRoutes(app: AppState) {
    val stack by app.stack.collectAsState()
    BackHandler(enabled = stack.size > 1) { app.pop() }
    // Telas largas (paisagem, tablet): o conteúdo fica numa coluna de no máximo 560 dp, centralizada (UI-002).
    Box(Modifier.fillMaxSize().background(KlefkiColors.ground), contentAlignment = Alignment.TopCenter) {
    Box(Modifier.fillMaxHeight().widthIn(max = MAX_CONTENT_WIDTH).fillMaxWidth()) {
        when (val route = stack.last()) {
            Route.Lock -> LockScreen(app)
            // Um só ponto de composição para a lista (a rolagem sobrevive); as folhas entram depois dela.
            Route.Codes, Route.AddChoice, Route.Request, is Route.GroupActions, is Route.AccountActions -> {
                // Depois de desbloquear a lista entra em fade de 200 ms (frame 2.2); voltando de outra tela, não.
                val fade = remember { app.consumeUnlockFade() }
                val enter = if (fade) rememberEnter(200).value else 1f
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = enter }) {
                    CodesScreen(app.codes, app)
                    if (route is Route.GroupActions) GroupActionsSheet(route.id, app)
                    if (route is Route.AccountActions) AccountActionsSheet(route.id, app)
                    if (route == Route.AddChoice) AddChoiceSheet(app)
                    if (route == Route.Request) RequestSheet(app.request)
                }
            }
            is Route.CreateGroup -> CreateGroupScreen(app, route.editId, route.preselect)
            Route.ScanQr -> ScanQrScreen(app)
            Route.EnterKey -> EnterKeyScreen(app)
            is Route.EditAccount -> EditAccountScreen(route.id, app)
            is Route.ShowSecret -> ShowSecretScreen(route.id, app)
            Route.Reorder -> ReorderScreen(app)
            Route.Settings -> SettingsScreen(app)
            Route.ClockSync -> ClockSyncScreen(app)
            Route.ExportBackup -> ExportScreen(app)
            Route.Import -> ImportScreen(app)
            Route.Cloud -> CloudScreen(app, onPrevious = { app.push(Route.CloudPrevious) })
            Route.CloudActivate -> ActivateCloudScreen(app)
            Route.CloudCode -> RecoveryCodeScreen(app)
            Route.CloudRestore -> RestoreCloudScreen(app)
            Route.CloudPrevious -> PreviousVersionScreen(app)
            Route.PairedComputers -> ComputersScreen(app)
            Route.PairComputer -> PairScreen(app)
            else -> Placeholder(route)
        }
    }
    }
}

// Telas das próximas tasks: só marcam o destino até existirem.
@Composable
private fun Placeholder(route: Route) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        BasicText(route.toString(), style = KlefkiType.md.copy(color = KlefkiColors.inkDim))
    }
}
