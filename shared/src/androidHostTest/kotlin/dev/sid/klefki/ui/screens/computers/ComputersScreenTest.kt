package dev.sid.klefki.ui.screens.computers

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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.model.Computer
import dev.sid.klefki.pairing.PairingCrypto
import dev.sid.klefki.pairing.RelayException
import dev.sid.klefki.platform.CameraStatus
import dev.sid.klefki.testing.FakeCameraAccess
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val NOW_SECONDS = 1_702_564_800L // 14 dez 2023, 14:40 UTC
private const val NOW = NOW_SECONDS * 1_000
private const val CHANNEL = "pAAAAAAAAAAAAAAAAAAAAA"
private const val DAY = 86_400_000L

private val NOTEBOOK = Computer("nAAAAAAAAAAAAAAAAAAAAA", "Notebook · Chrome", "http://relay", "k", NOW - 60_000)
private val DESKTOP = Computer("dAAAAAAAAAAAAAAAAAAAAA", "Desktop · Firefox", "http://relay", "k", NOW - 12 * DAY, NOW - 6 * DAY)

private class Fixture(computers: List<Computer> = emptyList(), camera: CameraStatus = CameraStatus.Granted, start: Route = Route.PairedComputers) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val platform = FakePlatform(camera = FakeCameraAccess(camera))
    val app = AppState(platform, { NOW_SECONDS }, scope, start = start)

    init {
        runBlocking {
            app.repo.load()
            computers.forEach { app.repo.addComputer(it) }
        }
    }

    val computers get() = app.repo.vault.value.computers

    fun qr(name: String = "Notebook · Chrome"): String = runBlocking {
        val pub = PairingCrypto.generateKeyPair().publicB64
        "klefki://pair?v=1&r=http%3A%2F%2Flocalhost%3A8787&c=$CHANNEL&k=$pub&n=${name.replace(" ", "+").replace("·", "%C2%B7")}"
    }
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
class ComputersScreenTest {
    private fun ComposeUiTest.show(f: Fixture) {
        setContent { Phone { AppRoutes(f.app) } }
        waitForIdle()
    }

    @Test
    fun listShowsTheNewestFirstWithWhenItWasPairedAndLastAsked() = runComposeUiTest {
        val f = Fixture(listOf(DESKTOP, NOTEBOOK))
        show(f)
        listOf(
            "Computadores pareados", "A extensão do navegador pede o código; o Klefki envia quando você abre o app.",
            "Notebook · Chrome", "Pareado em 14 dez · nenhum pedido ainda",
            "Desktop · Firefox", "Pareado em 2 dez · último pedido há 6 dias", "Parear computador",
        ).forEach { onNodeWithText(it).assertExists() }
        capture("computers-6-7-list")

        onNodeWithText("Parear computador").performClick()
        waitForIdle()
        assertEquals(listOf(Route.PairedComputers, Route.PairComputer), f.app.stack.value)
        f.scope.cancel()
    }

    @Test
    fun emptyStateLeadsToPairing() = runComposeUiTest {
        val f = Fixture()
        show(f)
        onNodeWithText("Nenhum computador").assertExists()
        onNodeWithText("Instale a extensão Klefki no navegador e leia o QR dela.").assertExists()
        capture("computers-6-10-empty")

        onNodeWithText("Parear computador").performClick()
        waitForIdle()
        assertEquals(Route.PairComputer, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun removingAsksFirstAndThenDeletesTheComputer() = runComposeUiTest {
        val f = Fixture(listOf(DESKTOP, NOTEBOOK))
        show(f)
        onNodeWithContentDescription("Remover Notebook · Chrome").performClick()
        waitForIdle()
        onNodeWithText("Remover Notebook · Chrome?").assertExists()
        onNodeWithText("Ele deixa de pedir códigos. Para usar de novo, pareie outra vez.").assertExists()
        capture("computers-6-10-remove")

        onNodeWithText("Cancelar").performClick()
        waitForIdle()
        assertEquals(2, f.computers.size)

        onNodeWithContentDescription("Remover Notebook · Chrome").performClick()
        waitForIdle()
        onNodeWithText("Remover").performClick()
        waitForIdle()
        assertEquals(listOf("Desktop · Firefox"), f.computers.map { it.name })
        onNodeWithText("Notebook · Chrome").assertDoesNotExist()
        f.scope.cancel()
    }

    @Test
    fun theNoticeOfANewPairingShowsAboveTheBar() = runComposeUiTest {
        val f = Fixture(listOf(DESKTOP, NOTEBOOK))
        f.app.computers.notice.value = "Notebook · Chrome pareado"
        show(f)
        onNodeWithText("Notebook · Chrome pareado").assertExists()
        capture("computers-6-10-paired")
        f.scope.cancel()
    }

    @Test
    fun aLongNameWrapsInsteadOfBeingCut() = runComposeUiTest {
        val long = "Estação de trabalho do escritório de Florianópolis · Microsoft Edge"
        val f = Fixture(listOf(NOTEBOOK.copy(name = long), DESKTOP))
        show(f)
        val tall = onNodeWithText(long).fetchSemanticsNode().size.height
        val short = onNodeWithText("Desktop · Firefox").fetchSemanticsNode().size.height
        assertTrue(tall > short, "the long name should take more than one line ($tall vs $short)")
        onNodeWithContentDescription("Remover $long").assertExists()
        capture("computers-long-name")
        f.scope.cancel()
    }

    @Test
    fun pairScreenAsksForTheExtensionQr() = runComposeUiTest {
        val f = Fixture(start = Route.PairComputer)
        show(f)
        onNodeWithText("Parear computador").assertExists()
        onNodeWithText("Aponte para o QR no popup da extensão").assertExists()
        assertTrue(f.platform.qrScanner.shown)
        capture("computers-6-8-pair")
        f.scope.cancel()
    }

    @Test
    fun aQrThatIsNotFromTheExtensionShowsTheInvalidState() = runComposeUiTest {
        val f = Fixture(start = Route.PairComputer)
        show(f)
        f.platform.qrScanner.scan("https://example.com")
        waitForIdle()
        onNodeWithText("Este QR não é de uma extensão Klefki").assertExists()
        capture("computers-6-10-invalid")
        f.scope.cancel()
    }

    @Test
    fun anExpiredQrTellsToOpenThePopupAgain() = runComposeUiTest {
        val f = Fixture(start = Route.PairComputer)
        show(f)
        f.platform.qrScanner.scan(f.qr())
        waitForIdle()
        onNodeWithText("Pareando…").assertExists()
        waitUntil(timeoutMillis = 15_000) { runCatching { onNodeWithText("QR expirado. Abra o popup da extensão de novo.").assertExists() }.isSuccess }
        capture("computers-6-10-expired")
        assertTrue(f.computers.isEmpty())
        f.scope.cancel()
    }

    @Test
    fun aRelayThatIsDownOffersToTryAgain() = runComposeUiTest {
        val f = Fixture(start = Route.PairComputer)
        f.platform.relay.failWith = RelayException(503)
        show(f)
        f.platform.qrScanner.scan(f.qr())
        waitForIdle()
        onNodeWithText("Sem conexão com o repasse.").assertExists()
        capture("computers-pair-offline")

        f.platform.relay.failWith = null
        f.platform.relay.extensionConsumesPair = true
        onNodeWithText("Tentar de novo").performClick()
        waitUntil(timeoutMillis = 5_000) { f.computers.isNotEmpty() }
        waitForIdle()
        assertEquals("Notebook · Chrome", f.computers.single().name)
        f.scope.cancel()
    }

    @Test
    fun pairingBringsBackTheListWithTheNewComputerAndTheNotice() = runComposeUiTest {
        val f = Fixture(listOf(DESKTOP))
        f.app.push(Route.PairComputer)
        f.platform.relay.extensionConsumesPair = true
        show(f)
        f.platform.qrScanner.scan(f.qr())
        waitUntil(timeoutMillis = 5_000) { f.app.route.value == Route.PairedComputers }
        waitForIdle()
        assertEquals(listOf("Desktop · Firefox", "Notebook · Chrome"), f.computers.map { it.name })
        onNodeWithText("Notebook · Chrome pareado").assertExists()
        f.scope.cancel()
    }

    @Test
    fun deniedCameraShowsTheDeniedStateOfFrame610() = runComposeUiTest {
        val f = Fixture(camera = CameraStatus.DeniedForever, start = Route.PairComputer)
        show(f)
        onNodeWithText("Sem acesso à câmera").assertExists()
        onNodeWithText("O Klefki precisa da câmera para ler o QR da extensão. Libere em Ajustes do aparelho.").assertExists()
        onNodeWithText("Digitar chave").assertDoesNotExist()
        capture("computers-6-10-denied")

        onNodeWithText("Abrir ajustes").performClick()
        assertEquals(1, f.platform.camera.settingsOpened)
        f.scope.cancel()
    }
}
