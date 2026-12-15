package dev.sid.klefki

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.screens.codes.CodesScreen
import dev.sid.klefki.ui.screens.groups.CreateGroupScreen
import dev.sid.klefki.ui.screens.groups.GroupActionsSheet
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.KlefkiType
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Clock

const val APP_NAME = "Klefki"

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
) {
    CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
        KlefkiTheme {
            val scope = rememberCoroutineScope()
            val app = remember {
                val millis = { Clock.System.now().toEpochMilliseconds() }
                AppState(platform, { millis() / 1_000 }, scope, windowFocused, visible, millis)
            }
            var loaded by remember { mutableStateOf(false) }
            LaunchedEffect(app) {
                app.repo.load()
                loaded = true
            }
            val stack by app.stack.collectAsState()
            BackHandler(enabled = stack.size > 1) { app.pop() }
            Box(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
                if (loaded) {
                    when (val route = stack.last()) {
                        // Um só ponto de composição para a lista (a rolagem sobrevive); as folhas entram depois dela.
                        Route.Codes, is Route.GroupActions -> Box(Modifier.fillMaxSize()) {
                            CodesScreen(app.codes, app)
                            if (route is Route.GroupActions) GroupActionsSheet(route.id, app)
                        }
                        is Route.CreateGroup -> CreateGroupScreen(app, route.editId)
                        else -> Placeholder(route)
                    }
                }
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
