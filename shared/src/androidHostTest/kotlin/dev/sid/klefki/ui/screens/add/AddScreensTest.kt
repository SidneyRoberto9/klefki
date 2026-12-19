package dev.sid.klefki.ui.screens.add

import dev.sid.klefki.ui.hasFieldLabel
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.App
import dev.sid.klefki.otpauth.OtpAuthUri
import dev.sid.klefki.platform.CameraStatus
import dev.sid.klefki.platform.QrImageResult
import dev.sid.klefki.testing.FakeCameraAccess
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.screens.codes.CodesScreen
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.time.TimeSource
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val GITHUB = "otpauth://totp/GitHub:sidneyroberto9?secret=JBSWY3DPEHPK3PXP&issuer=GitHub"
private const val SECRET = "JBSW Y3DP EHPK 3PXP"
private const val BATCH_A = "otpauth-migration://offline?data=ChMKBQECAwQFEgFhGgFBIAEoATACEAEYAiAAKAU%3D"
private const val BATCH_B = "otpauth-migration://offline?data=ChMKBQECAwQFEgFhGgFCIAEoATACEAEYAiABKAU%3D"
private const val MIGRATION = "otpauth-migration://offline?data=ChMKBQECAwQFEgFhGgFCIAEoATAC"

private val SEEDED = listOf(
    "otpauth://totp/Google:sidney@gmail.com?secret=JBSWY3DPEHPK3PXP&issuer=Google",
    "otpauth://totp/Cloudflare:sidney@sidroberto.dev?secret=JBSWY3DPEHPK3PXP&issuer=Cloudflare",
    "otpauth://totp/AWS:root?secret=JBSWY3DPEHPK3PXP&issuer=AWS",
    "otpauth://totp/Bitwarden:sid@proton.me?secret=JBSWY3DPEHPK3PXP&issuer=Bitwarden",
    "otpauth://totp/Discord:sidroberto?secret=JBSWY3DPEHPK3PXP&issuer=Discord",
)

// Mais linhas que cabem na tela (844dp / 88dp): a conta nova, no fim, começa fora do quadro.
private val MANY = (1..14).map { "otpauth://totp/Servico$it:conta$it?secret=JBSWY3DPEHPK3PXP&issuer=Servico$it" }

private class Fixture(
    camera: CameraStatus = CameraStatus.Granted,
    seed: List<String> = emptyList(),
    load: Boolean = true,
    val visible: MutableStateFlow<Boolean> = MutableStateFlow(true),
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val platform = FakePlatform(camera = FakeCameraAccess(camera))
    val app = AppState(platform, { 12L }, scope, visible = visible, start = Route.Codes)

    init {
        if (load) {
            runBlocking {
                app.repo.load()
                seed.forEach { app.repo.add(OtpAuthUri.parse(it).getOrThrow()) }
            }
        }
    }

    fun open(route: Route) = app.push(route)

    val accounts get() = app.repo.vault.value.accounts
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

// O que o App monta para as rotas de adicionar conta: a lista com a folha por cima, o leitor e o formulário.
@Composable
private fun Host(f: Fixture) {
    val route by f.app.route.collectAsState()
    Box(Modifier.fillMaxSize()) {
        when (route) {
            Route.Codes, Route.AddChoice -> {
                CodesScreen(f.app.codes, f.app)
                if (route == Route.AddChoice) AddChoiceSheet(f.app)
            }
            Route.ScanQr -> ScanQrScreen(f.app)
            Route.EnterKey -> EnterKeyScreen(f.app)
            else -> Unit
        }
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class AddScreensTest {
    @Test
    fun choiceSheetMatchesFrame31AndLerQrOpensTheScanner() = runComposeUiTest {
        val f = Fixture(seed = listOf(GITHUB) + SEEDED)
        f.open(Route.AddChoice)
        setContent { Phone { Host(f) } }
        onNodeWithText("Aponte a câmera para o QR").assertExists()
        onNodeWithText("Cole ou digite o segredo Base32").assertExists()
        onNodeWithText(".totp, .json ou otpauth://").assertExists()
        capture("add-3-1-choice")

        onNodeWithText("Ler QR").performClick()
        waitForIdle()
        assertEquals(listOf(Route.Codes, Route.ScanQr), f.app.stack.value)
        f.scope.cancel()
    }

    @Test
    fun choiceSheetOpensTheKeyFormAndTheImport() = runComposeUiTest {
        val f = Fixture(seed = SEEDED)
        f.open(Route.AddChoice)
        setContent { Phone { Host(f) } }
        onNodeWithText("Digitar chave").performClick()
        waitForIdle()
        assertEquals(listOf(Route.Codes, Route.EnterKey), f.app.stack.value)

        f.app.pop()
        f.open(Route.AddChoice)
        waitForIdle()
        onNodeWithText("Importar backup").performClick()
        waitForIdle()
        assertEquals(listOf(Route.Codes, Route.Import), f.app.stack.value)
        f.scope.cancel()
    }

    @Test
    fun deniedForeverShowsTheDeniedScreenWithSettingsAndTypeKey() = runComposeUiTest {
        val f = Fixture(CameraStatus.DeniedForever)
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Sem acesso à câmera").assertExists()
        onNodeWithText("O Klefki precisa da câmera para ler o QR. Libere em Ajustes do aparelho ou digite a chave.").assertExists()
        assertEquals(0, f.platform.camera.requests)
        assertTrue(!f.platform.qrScanner.shown)
        capture("add-3-4-denied")

        onNodeWithText("Abrir ajustes").performClick()
        assertEquals(1, f.platform.camera.settingsOpened)
        onNodeWithText("Digitar chave").performClick()
        waitForIdle()
        assertEquals(Route.EnterKey, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun comingBackFromSettingsWithTheCameraGrantedReopensTheScanner() = runComposeUiTest {
        val f = Fixture(CameraStatus.DeniedForever)
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Sem acesso à câmera").assertExists()

        f.visible.value = false
        waitForIdle()
        f.platform.camera.status = CameraStatus.Granted
        f.visible.value = true
        waitForIdle()
        assertTrue(f.platform.qrScanner.shown)
        onNodeWithText("Sem acesso à câmera").assertDoesNotExist()
        f.scope.cancel()
    }

    @Test
    fun explainsThenAsksAndOpensTheCameraWhenGranted() = runComposeUiTest {
        val f = Fixture(CameraStatus.Denied)
        f.platform.camera.hold = true
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Ler o QR da conta").assertExists()
        onNodeWithText("O Klefki usa a câmera só para ler o QR. Nada é gravado nem enviado.").assertExists()
        assertEquals(1, f.platform.camera.requests)
        capture("add-3-4-asking")

        f.platform.camera.complete(CameraStatus.Granted)
        waitForIdle()
        assertTrue(f.platform.qrScanner.shown)
        onNodeWithText("Aponte para o QR que o serviço mostra").assertExists()
        f.scope.cancel()
    }

    @Test
    fun refusingThePermissionShowsTheDeniedScreen() = runComposeUiTest {
        val f = Fixture(CameraStatus.Denied)
        f.platform.camera.answer = CameraStatus.DeniedForever
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Sem acesso à câmera").assertExists()
        f.scope.cancel()
    }

    @Test
    fun scannerMatchesFrame32AndTheTorchAndTypeKeyButtonsWork() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        assertTrue(f.platform.qrScanner.shown)
        onNodeWithText("Ler QR").assertExists()
        onNodeWithText("Aponte para o QR que o serviço mostra").assertExists()
        capture("add-3-2-scan")

        onNodeWithContentDescription("Ligar lanterna").performClick()
        waitForIdle()
        assertTrue(f.platform.qrScanner.torch)
        onNodeWithText("Sem QR? Digitar chave").performClick()
        waitForIdle()
        assertEquals(listOf(Route.Codes, Route.EnterKey), f.app.stack.value)
        f.scope.cancel()
    }

    @Test
    fun aQrPickedFromAPictureIsPreviewedLikeACameraScanAndWarnsToDeleteIt() = runComposeUiTest {
        val f = Fixture(seed = SEEDED)
        f.platform.qrImage.result = QrImageResult.Found(GITHUB)
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Ler QR de uma imagem").performClick()
        waitForIdle()
        assertEquals(1, f.platform.qrImage.picks)
        onNodeWithText("Conta encontrada").assertExists()
        onNodeWithText("Apague a imagem depois: o QR guarda o segredo da conta.").assertExists()
        capture("add-3-4-found-image")

        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        assertEquals(6, f.accounts.size)
        onNodeWithText("GitHub adicionada").assertExists()
        f.scope.cancel()
    }

    @Test
    fun aPictureWithoutAQrShowsAShortMessageAndACanceledPickerShowsNothing() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Ler QR de uma imagem").performClick()
        waitForIdle()
        onNodeWithText("Conta encontrada").assertDoesNotExist()
        onNodeWithText("Não encontramos um QR nessa imagem. Tente uma captura mais nítida.").assertDoesNotExist()

        f.platform.qrImage.result = QrImageResult.NoQr
        onNodeWithText("Ler QR de uma imagem").performClick()
        waitForIdle()
        onNodeWithText("Não encontramos um QR nessa imagem. Tente uma captura mais nítida.").assertExists()
        f.scope.cancel()
    }

    @Test
    fun aGoogleExportPictureGoesToTheImport() = runComposeUiTest {
        val f = Fixture()
        f.platform.qrImage.result = QrImageResult.Found(MIGRATION)
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Ler QR de uma imagem").performClick()
        waitForIdle()
        assertEquals(listOf("B"), f.app.pendingImport?.accounts?.map { it.issuer })
        assertEquals(Route.Import, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun theDeniedCameraScreenStillOffersThePicture() = runComposeUiTest {
        val f = Fixture(CameraStatus.DeniedForever)
        f.platform.qrImage.result = QrImageResult.Found(GITHUB)
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Sem acesso à câmera").assertExists()
        onNodeWithText("Ler QR de uma imagem").performClick()
        waitForIdle()
        assertEquals(1, f.platform.qrImage.picks)
        onNodeWithText("Conta encontrada").assertExists()
        f.scope.cancel()
    }

    @Test
    fun aQrThatIsNotAnAccountShowsTheReasonAndKeepsLooking() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        f.platform.qrScanner.scan("https://example.com/login")
        waitForIdle()
        onNodeWithText("Este QR não é de uma conta 2FA. Use o QR da verificação em duas etapas.").assertExists()
        onNodeWithText("Sem QR? Digitar chave").assertExists()
        capture("add-3-4-invalid")

        f.platform.qrScanner.scan(GITHUB)
        waitForIdle()
        onNodeWithText("Conta encontrada").assertExists()
        onNodeWithText("Este QR não é de uma conta 2FA. Use o QR da verificação em duas etapas.").assertDoesNotExist()
        f.scope.cancel()
    }

    @Test
    fun aFoundAccountIsConfirmedThenSavedAndTheListShowsTheNotice() = runComposeUiTest {
        val f = Fixture(seed = SEEDED)
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        f.platform.qrScanner.scan(GITHUB)
        waitForIdle()
        onNodeWithText("GitHub").assertExists()
        onNodeWithText("sidneyroberto9").assertExists()
        onNodeWithText("TOTP · 30 s · 6 dígitos · SHA-1").assertExists()
        capture("add-3-4-found")

        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        assertEquals(6, f.accounts.size)
        assertEquals(Route.Codes, f.app.route.value)
        onNodeWithText("GitHub adicionada").assertExists()
        capture("add-3-4-saved")
        f.scope.cancel()
    }

    @Test
    fun otherQrsAreIgnoredWhileAnAccountAwaitsConfirmation() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        f.platform.qrScanner.scan(GITHUB)
        waitForIdle()
        f.platform.qrScanner.scan("https://example.com/login")
        f.platform.qrScanner.scan("otpauth://totp/Other:x?secret=JBSWY3DPEHPK3PXP&issuer=Other")
        f.platform.qrScanner.scan(MIGRATION)
        waitForIdle()
        onNodeWithText("Conta encontrada").assertExists()
        onNodeWithText("GitHub").assertExists()
        onNodeWithText("Other").assertDoesNotExist()
        onNodeWithText("Este QR não é de uma conta 2FA. Use o QR da verificação em duas etapas.").assertDoesNotExist()
        assertNull(f.app.pendingImport)
        assertEquals(Route.ScanQr, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun anUnnamedAccountGetsAFallbackTitleAndNotice() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        f.platform.qrScanner.scan("otpauth://totp/?secret=JBSWY3DPEHPK3PXP")
        waitForIdle()
        onNodeWithText("Conta sem nome").assertExists()
        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        onNodeWithText("Conta sem nome adicionada").assertExists()
        f.scope.cancel()
    }

    @Test
    fun readAnotherQrClosesTheResultAndKeepsScanning() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        f.platform.qrScanner.scan(GITHUB)
        waitForIdle()
        onNodeWithText("Ler outro QR").performClick()
        waitForIdle()
        onNodeWithText("Conta encontrada").assertDoesNotExist()
        onNodeWithText("Aponte para o QR que o serviço mostra").assertExists()
        assertTrue(f.accounts.isEmpty())
        f.scope.cancel()
    }

    @Test
    fun aQrOfASavedAccountAsksToReplaceOrKeepBoth() = runComposeUiTest {
        val f = Fixture(seed = listOf(GITHUB))
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        f.platform.qrScanner.scan("$GITHUB&digits=8")
        waitForIdle()
        onNodeWithText("GitHub · sidneyroberto9 já está salva").assertExists()
        onNodeWithText("Substituir troca o segredo da conta salva. Manter as duas cria outra entrada com o mesmo nome.").assertExists()
        capture("add-3-4-duplicate")

        onNodeWithText("Substituir").performClick()
        waitForIdle()
        assertEquals(1, f.accounts.size)
        assertEquals(8, f.accounts.single().digits)
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun keepBothAddsAnotherEntry() = runComposeUiTest {
        val f = Fixture(seed = listOf(GITHUB))
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        f.platform.qrScanner.scan(GITHUB)
        waitForIdle()
        onNodeWithText("Manter as duas").performClick()
        waitForIdle()
        assertEquals(2, f.accounts.size)
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun theFirstQrOfAGoogleBatchShowsTheProgressAndTheLastOneOpensTheImport() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        f.platform.qrScanner.scan(BATCH_A)
        waitForIdle()
        onNodeWithText("QR 1 de 2 lido. Leia os outros QR da exportação para importar todas as contas.").assertExists()
        assertEquals(Route.ScanQr, f.app.route.value)
        f.platform.qrScanner.scan(BATCH_B)
        waitForIdle()
        assertEquals(listOf("A", "B"), f.app.pendingImport?.accounts?.map { it.issuer })
        assertEquals(Route.Import, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun aGoogleExportQrHandsItsAccountsToTheImport() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ScanQr)
        setContent { Phone { Host(f) } }
        waitForIdle()
        f.platform.qrScanner.scan(MIGRATION)
        waitForIdle()
        assertEquals(listOf("B"), f.app.pendingImport?.accounts?.map { it.issuer })
        assertEquals(Route.Import, f.app.route.value)
        assertTrue(f.accounts.isEmpty())
        f.scope.cancel()
    }

    @Test
    fun theKeyFormStartsEmptyWithSaveOffAndMatchesFrame33() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Digitar chave").assertExists()
        onNodeWithText("ex.: GitHub").assertExists()
        onNodeWithText("usuário ou e-mail").assertExists()
        onNodeWithText("Chave Base32 que o serviço mostra junto do QR. Fica só neste aparelho, cifrada.").assertExists()
        onNodeWithText("Avançado").assertExists()
        onNodeWithText("TOTP · 6 dígitos · 30 s · SHA-1").assertExists()
        onNodeWithText("Salvar conta").assertIsNotEnabled()
        capture("add-3-5-empty")

        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Conta")).performTextInput("sidneyroberto9")
        onNode(hasFieldLabel("Segredo")).performTextInput("jbsw y3dp eh")
        waitForIdle()
        capture("add-3-3-enter")
        f.scope.cancel()
    }

    @Test
    fun backOnAnEditedKeyFormAsksBeforeDiscardingAndOnAnUntouchedOneLeavesAtOnce() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithContentDescription("Voltar").performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)

        f.open(Route.EnterKey)
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNodeWithContentDescription("Voltar").performClick()
        waitForIdle()
        onNodeWithText("Descartar o que digitou?").assertExists()
        assertEquals(Route.EnterKey, f.app.route.value)
        onNodeWithText("Continuar editando").performClick()
        waitForIdle()
        onNodeWithText("Descartar o que digitou?").assertDoesNotExist()
        onNodeWithContentDescription("Voltar").performClick()
        onNodeWithText("Descartar").performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun aFilledFormSavesTheCleanedKeyAndReturnsToTheList() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Conta")).performTextInput("sidneyroberto9")
        onNode(hasFieldLabel("Segredo")).performTextInput("jbsw-y3dp ehpk\n3pxp")
        waitForIdle()
        onNodeWithText("Salvar conta").assertIsEnabled()
        capture("add-3-5-filled")

        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        assertEquals("JBSWY3DPEHPK3PXP", f.accounts.single().secretBase32)
        assertEquals(Route.Codes, f.app.route.value)
        onNodeWithText("GitHub adicionada").assertExists()
        f.scope.cancel()
    }

    @Test
    fun enterOnAFieldMovesToTheNextAndDoneOnTheLastOneSaves() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Serviço")).performImeAction()
        onNode(hasFieldLabel("Conta")).assertIsFocused()
        onNode(hasFieldLabel("Conta")).performImeAction()
        onNode(hasFieldLabel("Segredo")).assertIsFocused()
        onNode(hasFieldLabel("Segredo")).performTextInput(SECRET)
        onNode(hasFieldLabel("Segredo")).performImeAction()
        waitForIdle()
        assertEquals("GitHub", f.accounts.single().issuer)
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun aNewAccountOnALongListShowsTheNoticeAndScrollsToItsRow() = runComposeUiTest {
        val f = Fixture(seed = MANY)
        f.open(Route.EnterKey)
        setContent {
            CompositionLocalProvider(LocalReduceMotion provides false) {
                KlefkiTheme { Box(Modifier.fillMaxSize().background(KlefkiColors.ground)) { AppRoutes(f.app) } }
            }
        }
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("Zeta")
        onNode(hasFieldLabel("Segredo")).performTextInput(SECRET)
        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        mainClock.advanceTimeBy(1500)
        onNodeWithText("Zeta adicionada").assertIsDisplayed()
        onNodeWithText("Zeta").assertIsDisplayed()
        f.scope.cancel()
    }

    @Test
    fun aBadKeyOnlyShowsItsReasonAfterTheFieldLosesFocus() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Segredo")).performTextInput("JBSW Y3DP EHPK 3PX1")
        waitForIdle()
        val reason = "O 1 no fim não existe em Base32. Use só letras A–Z e números 2–7."
        onNodeWithText(reason).assertDoesNotExist()
        onNodeWithText("Salvar conta").assertIsNotEnabled()

        onNode(hasFieldLabel("Conta")).performClick()
        waitForIdle()
        onNodeWithText(reason).assertExists()
        onNodeWithText("Salvar conta").assertIsNotEnabled()
        capture("add-3-5-invalid")
        f.scope.cancel()
    }

    @Test
    fun advancedOptionsOpenAndReachTheSavedAccount() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Segredo")).performTextInput(SECRET)
        onNodeWithText("Avançado").performClick()
        waitForIdle()
        onNodeWithText("Dígitos").assertExists()
        onNodeWithText("Período").assertExists()
        onNodeWithText("Algoritmo").assertExists()
        capture("add-3-5-advanced")

        onNodeWithText("7").performClick()
        onNode(hasFieldLabel("Período")).performTextReplacement("45")
        onNodeWithText("SHA-256").performClick()
        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        val saved = f.accounts.single()
        assertEquals(7, saved.digits)
        assertEquals(45, saved.periodSeconds)
        assertEquals(HashAlgorithm.SHA256, saved.algorithm)
        f.scope.cancel()
    }

    @Test
    fun openingAdvancedJumpsToTheOptionsWhenMotionIsReduced() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithText("Avançado").assertExists()
        mainClock.autoAdvance = false
        onNodeWithText("Avançado").performClick()
        repeat(2) { mainClock.advanceTimeByFrame() }
        val scrolled = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.VerticalScrollAxisRange] }
            .filter { it.maxValue() > 0f }
        assertTrue(scrolled.isNotEmpty() && scrolled.all { it.value() == it.maxValue() }, "sem animação o scroll já deve estar no fim")
        f.scope.cancel()
    }

    @Test
    fun theButtonWaitsWhileSavingAndOnlyOneAccountIsAdded() = runComposeUiTest {
        val f = Fixture()
        val gate = CompletableDeferred<Unit>()
        f.platform.secureStore.gate = gate
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Segredo")).performTextInput(SECRET)
        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        capture("add-3-5-saving")
        onNodeWithText("Salvar conta").assertIsNotEnabled()
        onNodeWithText("Salvar conta").performClick()

        gate.complete(Unit)
        waitForIdle()
        assertEquals(1, f.accounts.size)
        f.scope.cancel()
    }

    @Test
    fun aKeyOfASavedAccountAsksBeforeSaving() = runComposeUiTest {
        val f = Fixture(seed = listOf(GITHUB))
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Conta")).performTextInput("sidneyroberto9")
        onNode(hasFieldLabel("Segredo")).performTextInput(SECRET)
        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        onNodeWithText("GitHub · sidneyroberto9 já está salva").assertExists()
        assertEquals(1, f.accounts.size)
        onNodeWithText("Manter as duas").performClick()
        waitForIdle()
        assertEquals(2, f.accounts.size)
        f.scope.cancel()
    }

    @Test
    fun aFailedSaveSaysSoAndLetsTryAgain() = runComposeUiTest {
        val f = Fixture(load = false)
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Segredo")).performTextInput(SECRET)
        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        onNodeWithText("Não foi possível salvar a conta.").assertExists()
        onNodeWithText("Salvar conta").assertIsEnabled()
        assertEquals(Route.EnterKey, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun pasteFillsTheSecretFromTheClipboard() = runComposeUiTest {
        val clipboard = RuntimeEnvironment.getApplication().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("", "jbsw y3dp ehpk 3pxp"))
        val f = Fixture()
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNodeWithContentDescription("Colar").performClick()
        waitForIdle()
        onNodeWithText("Salvar conta").assertIsEnabled()
        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        assertEquals("JBSWY3DPEHPK3PXP", f.accounts.single().secretBase32)
        f.scope.cancel()
    }

    @Test
    fun theScanIconSwapsTheKeyFormForTheScanner() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EnterKey)
        setContent { Phone { Host(f) } }
        waitForIdle()
        onNodeWithContentDescription("Ler QR").performClick()
        waitForIdle()
        assertEquals(listOf(Route.Codes, Route.ScanQr), f.app.stack.value)
        f.scope.cancel()
    }

    @Test
    fun theWholeFlowFromAnEmptyListToTheAddedNotice() = runComposeUiTest {
        val platform = FakePlatform()
        setContent { Phone { App(platform, reduceMotion = true, timeSource = TimeSource.Monotonic) } }
        waitForIdle()
        onNodeWithText("Nenhuma conta ainda").assertExists()
        onNodeWithText("Adicionar conta").performClick()
        waitForIdle()
        onNodeWithText("Digitar chave").performClick()
        waitForIdle()
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Segredo")).performTextInput(SECRET)
        onNodeWithText("Salvar conta").performClick()
        waitForIdle()
        onNodeWithText("GitHub adicionada").assertExists()
        onNodeWithText("GitHub").assertExists()
    }
}
