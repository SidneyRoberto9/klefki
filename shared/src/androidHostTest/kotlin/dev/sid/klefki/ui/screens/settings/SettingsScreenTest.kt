package dev.sid.klefki.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 52_367 s = 14:32:47 em UTC, a hora do aparelho no frame 6.6.
private class Fixture(offset: Long? = null) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val platform = FakePlatform().also { it.networkTime.offset = offset }
    val app = AppState(platform, { 52_367L }, scope, start = Route.Settings)

    init {
        runBlocking { app.repo.load() }
    }

    val settings get() = app.repo.vault.value.settings
}

// Barra de status (24dp) e área de gestos (52dp) não existem no Robolectric; os espaçadores fazem a captura bater com o frame.
@Composable
private fun Phone(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalReduceMotion provides true) {
        KlefkiTheme {
            Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
                Box(Modifier.height(24.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                Box(Modifier.height(52.dp))
            }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class SettingsScreenTest {
    private fun ComposeUiTest.show(f: Fixture) {
        setContent { Phone { AppRoutes(f.app) } }
        waitForIdle()
    }

    @Test
    fun showsTheRowsOfFrame61WithoutTheClockRowWhenThereIsNoNetworkTime() = runComposeUiTest {
        val f = Fixture()
        show(f)
        listOf(
            "Ajustes", "segurança", "Bloquear após", "Bloquear capturas de tela", "códigos", "Limpar área de transferência",
            "Só com o app aberto", "backup", "Exportar backup", "Importar backup", "sobre", "Versão", "1.0.0",
        ).forEach { onNodeWithText(it).assertExists() }
        assertEquals(2, onAllNodesWithTextCount("30 s"))
        onNodeWithText("Sincronia do relógio").assertDoesNotExist()
        capture("settings-6-1")
    }

    @Test
    fun aboutShowsTheRecentFailuresOnlyWhenThereAreSome() = runComposeUiTest {
        val f = Fixture()
        show(f)
        onNodeWithText("Falhas recentes").assertDoesNotExist()

        f.app.diagnostics.record("nuvem", IOException("sem rede"))
        waitForIdle()

        onNodeWithText("Falhas recentes").assertExists()
        onNodeWithText("nuvem · rede ou disco · 14:32").assertExists()
        f.scope.cancel()
    }

    @Test
    fun switchingOffBlockScreenshotsAppliesItAtOnceAndPersists() = runComposeUiTest {
        val f = Fixture()
        show(f)
        onNodeWithText("Bloquear capturas de tela").performClick()
        waitForIdle()
        assertFalse(f.platform.screenSecurity.blocked)
        assertFalse(f.settings.blockScreenshots)
        assertTrue(f.platform.secureStore.writes > 0)
        f.scope.cancel()
    }

    @Test
    fun theClockRowShowsOkWhenTheOffsetIsSmall() = runComposeUiTest {
        val f = Fixture(offset = 1)
        show(f)
        waitUntil(timeoutMillis = 2_000) { onAllNodesWithTextCount("Sincronia do relógio") == 1 }
        onNodeWithText("Comparado à hora de rede").assertExists()
        onNodeWithText("ok · ±1 s").assertExists()
        f.scope.cancel()
    }

    @Test
    fun theClockRowWarnsWhenTheDeviceIsOffByFifteenSecondsOrMore() = runComposeUiTest {
        val f = Fixture(offset = 20)
        show(f)
        waitUntil(timeoutMillis = 2_000) { onAllNodesWithTextCount("Sincronia do relógio") == 1 }
        onNodeWithText("-20 s").assertExists()
        onNodeWithText("Comparado à hora de rede").assertExists()
        f.scope.cancel()
    }

    @Test
    fun lockAfterOpensTheSheetOfFrame66AndSavesTheChoice() = runComposeUiTest {
        val f = Fixture()
        show(f)
        onNodeWithText("Bloquear após").performClick()
        waitForIdle()
        listOf("Tempo fora do app até pedir a digital", "Imediatamente", "1 min", "5 min").forEach { onNodeWithText(it).assertExists() }
        capture("settings-6-6-sheet")

        onNodeWithText("5 min").performClick()
        waitForIdle()
        assertEquals(300, f.settings.lockAfterSeconds)
        onNodeWithText("Imediatamente").assertDoesNotExist()
        onNodeWithText("5 min").assertExists()
        f.scope.cancel()
    }

    @Test
    fun clipboardClearOpensItsSheetAndSavesTheChoice() = runComposeUiTest {
        val f = Fixture()
        show(f)
        onNodeWithText("Limpar área de transferência").performClick()
        waitForIdle()
        onNodeWithText("1 min").performClick()
        waitForIdle()
        assertEquals(60, f.settings.clipboardClearSeconds)
        f.scope.cancel()
    }

    @Test
    fun backupAndImportRowsOpenTheirScreens() = runComposeUiTest {
        val f = Fixture()
        show(f)
        onNodeWithText("Exportar backup").performClick()
        waitForIdle()
        assertEquals(Route.ExportBackup, f.app.route.value)
        f.app.pop()
        onNodeWithText("Importar backup").performClick()
        waitForIdle()
        assertEquals(Route.Import, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun exportBackupSaysWhenTheLastBackupWasMade() = runComposeUiTest {
        val f = Fixture()
        runBlocking { f.app.repo.updateSettings { it.copy(lastBackupAt = 32_752L, lastBackupAccounts = 12) } }
        show(f)
        onNodeWithText("Último: hoje às 09:05 · 12 contas").assertExists()
        f.scope.cancel()
    }

    @Test
    fun theEndOfTheListMatchesFrame66() = runComposeUiTest {
        val f = Fixture(offset = 1)
        show(f)
        waitUntil(timeoutMillis = 2_000) { onAllNodesWithTextCount("Sincronia do relógio") == 1 }
        onNodeWithText("Versão").performScrollTo()
        capture("settings-6-6-end")
        f.scope.cancel()
    }

    private fun ComposeUiTest.openClockSync(f: Fixture) {
        show(f)
        waitUntil(timeoutMillis = 2_000) { onAllNodesWithTextCount("Sincronia do relógio") == 1 }
        onNodeWithText("Sincronia do relógio").performClick()
        waitForIdle()
    }

    @Test
    fun tappingTheWarnClockRowOpensTheClockSyncScreenOfFrame66() = runComposeUiTest {
        val f = Fixture(offset = -47)
        openClockSync(f)
        assertEquals(Route.ClockSync, f.app.route.value)
        listOf(
            "+47 s", "relógio do aparelho adiantado", "Hora do aparelho", "14:32:47", "Hora da rede", "14:32:00", "Fonte",
            "hora de rede do Android", "Abrir ajustes de data e hora", "Verificar de novo",
            "O TOTP depende da hora. Com mais de 30 s de diferença, o serviço recusa o código, mesmo digitado certo.",
            "Ative “Data e hora automáticas” no Android e volte aqui.",
            "Compara com a hora de rede do Android. É uma dica, não segurança.",
        ).forEach { onNodeWithText(it).assertExists() }
        capture("settings-6-6-clock")
        f.scope.cancel()
    }

    @Test
    fun anOkClockRowIsNotClickable() = runComposeUiTest {
        val f = Fixture(offset = 1)
        openClockSync(f)
        assertEquals(Route.Settings, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun checkAgainReadsTheNetworkTimeAgain() = runComposeUiTest {
        val f = Fixture(offset = -47)
        openClockSync(f)
        f.platform.networkTime.offset = -50
        onNodeWithText("Verificar de novo").performClick()
        waitUntil(timeoutMillis = 2_000) { onAllNodesWithTextCount("+50 s") == 1 }
        onNodeWithText("+47 s").assertDoesNotExist()
        f.scope.cancel()
    }

    @Test
    fun openDateSettingsCallsThePlatform() = runComposeUiTest {
        val f = Fixture(offset = -47)
        openClockSync(f)
        onNodeWithText("Abrir ajustes de data e hora").performClick()
        waitForIdle()
        assertEquals(1, f.platform.clockSettings.opened)
        f.scope.cancel()
    }

    private fun ComposeUiTest.onAllNodesWithTextCount(text: String) =
        onAllNodesWithText(text).fetchSemanticsNodes().size
}
