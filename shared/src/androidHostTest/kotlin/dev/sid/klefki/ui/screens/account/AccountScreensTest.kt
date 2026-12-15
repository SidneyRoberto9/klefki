package dev.sid.klefki.ui.screens.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Vault
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import dev.sid.klefki.vault.VaultCodec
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val SECRET = Base32.encode("12345678901234567890".encodeToByteArray())

private val SEED = listOf(
    "GitHub" to "sidneyroberto9",
    "Google" to "sidney.roberto.cavalcante@gmail.com",
    "Cloudflare" to "sidney@sidroberto.dev",
    "AWS" to "root",
    "Bitwarden" to "sid@proton.me",
    "Discord" to "sidroberto",
)

private class Fixture(seed: List<Pair<String, String>> = SEED, broken: Account? = null) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val platform = FakePlatform()
    val app: AppState

    init {
        if (broken != null) platform.secureStore.bytes = VaultCodec.encode(Vault(accounts = listOf(broken)))
        app = AppState(platform, { 13L }, scope, start = Route.Codes)
        runBlocking {
            app.repo.load()
            seed.forEach { (issuer, label) -> app.repo.add(ParsedAccount(issuer, label, TotpParams(Base32.decode(SECRET)))) }
        }
    }

    val accounts get() = app.repo.vault.value.accounts

    fun id(issuer: String) = accounts.first { it.issuer == issuer }.id

    fun open(route: Route) = app.push(route)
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

private const val GROUPED_SECRET = "GEZD GNBV GY3T QOJQ GEZD GNBV GY3T QOJQ"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class AccountScreensTest {
    private fun ComposeUiTest.show(f: Fixture) = setContent { Phone { AppRoutes(f.app) } }

    private fun ComposeUiTest.handles() = onAllNodesWithTag("reorder-handle", useUnmergedTree = true)

    private fun SemanticsNodeInteraction.customAction(label: String) =
        fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == label }

    @Test
    fun longPressingARowOpensTheActionsSheetOfFrame41() = runComposeUiTest {
        val f = Fixture()
        show(f)
        onAllNodesWithTag("account-row")[0].performTouchInput { longClick() }
        waitForIdle()
        assertEquals(Route.AccountActions(f.id("GitHub")), f.app.route.value)
        listOf("Copiar código", "Editar", "Mover para grupo", "Mostrar segredo", "Pede a digital", "Reordenar contas", "Excluir")
            .forEach { onNodeWithText(it).assertExists() }
        capture("account-4-1-actions")

        onNodeWithText("Editar").performClick()
        waitForIdle()
        assertEquals(listOf(Route.Codes, Route.EditAccount(f.id("GitHub"))), f.app.stack.value)
        f.scope.cancel()
    }

    @Test
    fun theSheetCopiesTheCodeAndClosesItself() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.AccountActions(f.id("GitHub")))
        show(f)
        onNodeWithText("Copiar código").performClick()
        waitForIdle()
        assertEquals(listOf("755224"), f.platform.clipboard.copied)
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun theSheetOpensReorderAndShowSecretReplacingItself() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.AccountActions(f.id("AWS")))
        show(f)
        onNodeWithText("Reordenar contas").performClick()
        waitForIdle()
        assertEquals(listOf(Route.Codes, Route.Reorder), f.app.stack.value)
        f.app.pop()
        f.open(Route.AccountActions(f.id("AWS")))
        waitForIdle()
        onNodeWithText("Mostrar segredo").performClick()
        waitForIdle()
        assertEquals(listOf(Route.Codes, Route.ShowSecret(f.id("AWS"))), f.app.stack.value)
        f.scope.cancel()
    }

    @Test
    fun movingToAGroupPutsTheAccountThereAndMovingOutTakesItBack() = runComposeUiTest {
        val f = Fixture()
        runBlocking { f.app.groups.save(null, "Trabalho", listOf(f.id("AWS"))) }
        val group = f.app.repo.vault.value.groups.single().id
        f.open(Route.AccountActions(f.id("GitHub")))
        show(f)
        onNodeWithText("Mover para grupo").performClick()
        waitForIdle()
        onAllNodesWithText("Trabalho").onLast().performClick()
        waitForIdle()
        assertEquals(group, f.accounts.first { it.issuer == "GitHub" }.groupId)
        assertEquals(Route.Codes, f.app.route.value)

        f.open(Route.AccountActions(f.id("GitHub")))
        waitForIdle()
        onNodeWithText("Mover para grupo").performClick()
        waitForIdle()
        onNodeWithText("Sem grupo").performClick()
        waitForIdle()
        assertNull(f.accounts.first { it.issuer == "GitHub" }.groupId)
        f.scope.cancel()
    }

    @Test
    fun deletingFromTheSheetAsksWithTheNameThenReturnsToTheListWithUndo() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.AccountActions(f.id("GitHub")))
        show(f)
        onNodeWithText("Excluir").performClick()
        waitForIdle()
        onNodeWithText("Excluir GitHub?").assertExists()
        onNodeWithText("sidneyroberto9 deixa de gerar códigos neste aparelho", substring = true).assertExists()
        onNodeWithText("Cancelar").performClick()
        waitForIdle()
        assertEquals(6, f.accounts.size)
        assertEquals(Route.Codes, f.app.route.value)

        f.open(Route.AccountActions(f.id("GitHub")))
        waitForIdle()
        onNodeWithText("Excluir").performClick()
        waitForIdle()
        onNodeWithText("Excluir").performClick()
        waitForIdle()
        assertEquals(listOf("Google", "Cloudflare", "AWS", "Bitwarden", "Discord"), f.accounts.map { it.issuer })
        assertEquals(Route.Codes, f.app.route.value)
        onNodeWithText("Conta GitHub excluída").assertExists()

        onNodeWithText("Desfazer").performClick()
        waitForIdle()
        assertEquals("GitHub", f.accounts.first().issuer)
        assertNull(f.app.account.deleted.value)
        f.scope.cancel()
    }

    @Test
    fun editingTheNicknamePersistsAndGoesBack() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EditAccount(f.id("GitHub")))
        show(f)
        onNodeWithText("Editar conta").assertExists()
        onNodeWithText("Salvar").assertIsNotEnabled()
        onNodeWithText("TOTP · 30 s · 6 dígitos · SHA-1. Vêm do QR e não mudam.").assertExists()
        capture("account-4-5-edit-unchanged")

        onNodeWithContentDescription("Apelido").performTextInput("Pessoal")
        waitForIdle()
        onNodeWithText("Salvar").assertIsEnabled()
        capture("account-4-2-edit")
        onNodeWithText("Salvar").performClick()
        waitForIdle()
        val saved = f.accounts.first { it.issuer == "GitHub" }
        assertEquals("Pessoal", saved.nickname)
        assertEquals(SECRET, saved.secretBase32)
        assertEquals(Route.Codes, f.app.route.value)
        onNodeWithText("Pessoal · sidneyroberto9").assertExists()
        f.scope.cancel()
    }

    @Test
    fun anEmptyServiceNameTurnsSaveOffAndSaysWhy() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EditAccount(f.id("GitHub")))
        show(f)
        onNodeWithContentDescription("Serviço").performTextReplacement("")
        waitForIdle()
        onNodeWithText("Dê um nome ao serviço.").assertExists()
        onNodeWithText("Nome do serviço").assertExists()
        onNodeWithText("Salvar").assertIsNotEnabled()
        capture("account-4-5-edit-empty-name")
        f.scope.cancel()
    }

    @Test
    fun deletingFromTheEditScreenConfirmsAndReturnsToTheList() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EditAccount(f.id("GitHub")))
        show(f)
        onNodeWithText("Excluir conta").performClick()
        waitForIdle()
        onNodeWithText("Excluir GitHub?").assertExists()
        capture("account-4-5-delete-confirm")
        onNodeWithText("Excluir").performClick()
        waitForIdle()
        assertTrue(f.accounts.none { it.issuer == "GitHub" })
        assertEquals(listOf(Route.Codes), f.app.stack.value)
        capture("account-4-5-deleted")
        f.scope.cancel()
    }

    @Test
    fun anAccountWithAnInvalidSecretOpensForEditingAndCanBeDeleted() = runComposeUiTest {
        val broken = Account("bad", "DigitalOcean", "sidney@sidroberto.dev", null, "1!?", HashAlgorithm.SHA1, 6, 30, null, 1L)
        val f = Fixture(seed = emptyList(), broken = broken)
        f.open(Route.EditAccount("bad"))
        show(f)
        onNodeWithText("Editar conta").assertExists()
        onNodeWithContentDescription("Apelido").performTextInput("x")
        waitForIdle()
        onNodeWithText("Salvar").performClick()
        waitForIdle()
        onNodeWithText("Não foi possível salvar a conta.").assertExists()
        onNodeWithText("Excluir conta").performClick()
        waitForIdle()
        onNodeWithText("Excluir").performClick()
        waitForIdle()
        assertTrue(f.accounts.isEmpty())
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun showingTheSecretWithACanceledAuthShowsNothingAndGoesBack() = runComposeUiTest {
        val f = Fixture()
        f.platform.biometric.result = AuthResult.Canceled
        f.open(Route.ShowSecret(f.id("GitHub")))
        show(f)
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        assertEquals(1, f.platform.biometric.prompts.size)
        onAllNodesWithText(GROUPED_SECRET).assertCountEquals(0)
        onAllNodesWithTag("secret-qr").assertCountEquals(0)
        f.scope.cancel()
    }

    @Test
    fun theSecretAppearsOnlyAfterTheAuthAndMatchesFrame43() = runComposeUiTest {
        val f = Fixture()
        f.platform.biometric.hold = true
        f.open(Route.ShowSecret(f.id("GitHub")))
        show(f)
        waitForIdle()
        assertEquals("Ver segredo do GitHub", f.platform.biometric.prompts.single().first)
        onNodeWithText("Mostrar segredo").assertExists()
        onAllNodesWithTag("secret-qr").assertCountEquals(0)
        capture("account-4-5-secret-auth")

        f.platform.biometric.complete(AuthResult.Success)
        waitForIdle()
        onNodeWithText("Quem vê este QR gera seus códigos. Não mostre a ninguém.").assertExists()
        onNodeWithTag("secret-qr").assertExists()
        onNodeWithText("Segredo (Base32)").assertExists()
        onNodeWithText("Digite este segredo se o outro app não ler o QR").assertExists()
        onNodeWithText("Desbloqueado com a digital. A tela fecha sozinha.").assertExists()
        onNodeWithText("Capturas de tela ficam bloqueadas aqui").assertExists()
        capture("account-4-3-secret")
        f.scope.cancel()
    }

    @Test
    fun copyingTheSecretIsSensitiveAndMarksTheField() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ShowSecret(f.id("GitHub")))
        show(f)
        waitForIdle()
        onNodeWithContentDescription("Copiar segredo").performClick()
        waitForIdle()
        assertEquals(listOf(SECRET), f.platform.clipboard.copied)
        onNodeWithText("Copiado").assertExists()
        capture("account-4-5-secret-copied")
        f.scope.cancel()
    }

    @Test
    fun theScreenIsSecureWhileTheSecretShowsAndRestoresTheSettingAfter() = runComposeUiTest {
        val f = Fixture()
        runBlocking { f.app.repo.updateSettings(f.app.repo.vault.value.settings.copy(blockScreenshots = false)) }
        f.platform.screenSecurity.blocked = false
        f.open(Route.ShowSecret(f.id("GitHub")))
        show(f)
        waitForIdle()
        assertTrue(f.platform.screenSecurity.blocked)
        f.app.pop()
        waitForIdle()
        assertEquals(false, f.platform.screenSecurity.blocked)
        f.scope.cancel()
    }

    @Test
    fun lockingTheAppDropsTheSecretScreenAndRestoresTheScreenSetting() = runComposeUiTest {
        val f = Fixture()
        runBlocking { f.app.repo.updateSettings(f.app.repo.vault.value.settings.copy(blockScreenshots = false)) }
        f.open(Route.ShowSecret(f.id("GitHub")))
        show(f)
        waitForIdle()
        onNodeWithText("Segredo (Base32)").assertExists()
        f.app.lockNow()
        waitForIdle()
        onAllNodesWithText("Segredo (Base32)").assertCountEquals(0)
        onAllNodesWithTag("secret-qr").assertCountEquals(0)
        assertEquals(false, f.platform.screenSecurity.blocked)
        f.scope.cancel()
    }

    @Test
    fun theSecretScreenClosesByItselfAfterAMinute() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.ShowSecret(f.id("GitHub")))
        show(f)
        waitForIdle()
        mainClock.advanceTimeBy(59_000)
        assertEquals(Route.ShowSecret(f.id("GitHub")), f.app.route.value)
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun draggingTheHandleMovesTheAccountInTheVaultAndMatchesFrame44() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.Reorder)
        show(f)
        waitForIdle()
        onNodeWithText("Arraste pela alça. Códigos ficam ocultos.").assertExists()
        handles().assertCountEquals(6)
        capture("account-4-4-reorder-rest")

        handles()[0].performTouchInput {
            down(center)
            moveBy(Offset(0f, 150f))
            moveBy(Offset(0f, 150f))
        }
        waitForIdle()
        capture("account-4-4-reorder-dragging")
        handles()[0].performTouchInput {
            moveBy(Offset(0f, 52f))
            up()
        }
        waitForIdle()
        assertEquals(listOf("Google", "Cloudflare", "GitHub", "AWS", "Bitwarden", "Discord"), f.accounts.map { it.issuer })
        f.scope.cancel()
    }

    @Test
    fun theMoveActionsOfEachRowWorkWithoutDragging() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.Reorder)
        show(f)
        waitForIdle()
        val rows = onAllNodesWithTag("reorder-row")
        assertNull(rows[0].customAction("Mover para cima"))
        runOnUiThread { rows[0].customAction("Mover para baixo")!!.action() }
        waitForIdle()
        assertEquals(listOf("Google", "GitHub", "Cloudflare", "AWS", "Bitwarden", "Discord"), f.accounts.map { it.issuer })
        onNodeWithContentDescription("GitHub, posição 2 de 6").assertExists()
        runOnUiThread { onAllNodesWithTag("reorder-row")[1].customAction("Mover para cima")!!.action() }
        waitForIdle()
        assertEquals("GitHub", f.accounts.first().issuer)
        assertNull(onAllNodesWithTag("reorder-row")[5].customAction("Mover para baixo"))
        f.scope.cancel()
    }

    @Test
    fun doneLeavesTheReorderScreen() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.Reorder)
        show(f)
        onNodeWithText("Concluir").performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }
}
