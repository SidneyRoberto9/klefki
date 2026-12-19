package dev.sid.klefki.ui.screens.account

import dev.sid.klefki.ui.hasFieldLabel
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithContentDescription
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
import dev.sid.klefki.ui.screens.codes.CodesItem
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import dev.sid.klefki.vault.VaultCodec
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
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

private class Fixture(seed: List<Pair<String, String>> = SEED, broken: Account? = null, val platform: FakePlatform = FakePlatform()) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val visible = MutableStateFlow(true)
    val time = TestTimeSource()
    val app: AppState

    init {
        if (broken != null) platform.secureStore.bytes = VaultCodec.encode(Vault(accounts = listOf(broken)))
        app = AppState(platform, { 13L }, scope, visible = visible, start = Route.Codes, timeSource = time)
        scope.launch { app.codes.items.collect {} }
        runBlocking {
            app.repo.load()
            seed.forEach { (issuer, label) -> app.repo.add(ParsedAccount(issuer, label, TotpParams(Base32.decode(SECRET)))) }
        }
    }

    val accounts get() = app.repo.vault.value.accounts

    fun id(issuer: String) = accounts.first { it.issuer == issuer }.id

    fun open(route: Route) = app.push(route)

    fun group(name: String, vararg ids: String): String = runBlocking {
        app.groups.save(null, name, ids.toList())
        app.groups.notice.value = null
        app.repo.vault.value.groups.first { it.name == name }.id
    }
}

// Barra de status (24dp) e área de gestos (52dp) não existem no Robolectric; os espaçadores fazem a captura bater com o frame.
@Composable
private fun Phone(reduceMotion: Boolean = true, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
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
    private fun ComposeUiTest.show(f: Fixture, reduceMotion: Boolean = true) =
        setContent { Phone(reduceMotion) { AppRoutes(f.app) } }

    // Excluir espera um quadro para a lista escolher a saída da linha; o relógio de teste precisa andar.
    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(100)
        waitForIdle()
    }

    private fun ComposeUiTest.rowTitles() = onAllNodesWithTag("reorder-row").fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.Text].first().text }

    private fun SemanticsNodeInteraction.actionLabels() =
        fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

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
        listOf("Copiar código", "Editar", "Fixar no topo", "Mover para grupo", "Mostrar segredo", "Pede o desbloqueio", "Reordenar contas", "Excluir")
            .forEach { onNodeWithText(it).assertExists() }
        capture("account-4-1-actions")
        // A linha da conta fica acesa por cima do véu: o véu tem um vão exatamente onde ela está.
        assertEquals(onAllNodesWithTag("account-row")[0].fetchSemanticsNode().boundsInRoot, f.app.litBounds.value)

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
    fun pinningFromTheSheetPutsTheAccountOnTopAndTheSheetThenOffersToUnpin() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.AccountActions(f.id("AWS")))
        show(f)
        onNodeWithText("Fixar no topo").performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        assertEquals(true, f.accounts.first { it.issuer == "AWS" }.pinned)
        assertEquals("AWS", f.app.codes.items.value.filterIsInstance<CodesItem.Row>().first().account.issuer)

        f.open(Route.AccountActions(f.id("AWS")))
        waitForIdle()
        onNodeWithText("Fixar no topo").assertDoesNotExist()
        onNodeWithText("Desafixar").performClick()
        waitForIdle()
        assertEquals(false, f.accounts.first { it.issuer == "AWS" }.pinned)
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
    fun theTrashScreenFromSettingsRestoresDeletesForeverAndEmpties() = runComposeUiTest {
        val f = Fixture()
        runBlocking { listOf("GitHub", "AWS", "Discord").forEach { f.app.account.delete(f.id(it)) } }
        f.open(Route.Settings)
        show(f)
        onNodeWithText("3 contas").assertExists()
        onNodeWithText("Lixeira").performClick()
        waitForIdle()
        assertEquals(Route.Trash, f.app.route.value)
        onNodeWithText("Contas excluídas ficam aqui por 90 dias. Depois somem deste e dos outros aparelhos.").assertExists()
        onAllNodesWithText("Some em 90 dias").assertCountEquals(3)
        capture("trash")

        onNodeWithContentDescription("Restaurar GitHub").performClick()
        waitForIdle()
        assertEquals("GitHub", f.accounts.last().issuer) // volta no fim da lista
        onNodeWithText("Conta GitHub restaurada").assertExists()

        onNodeWithContentDescription("Apagar AWS de vez").performClick()
        waitForIdle()
        onNodeWithText("Apagar AWS de vez?").assertExists()
        onNodeWithText("O segredo some deste aparelho e da nuvem. Só volta com um backup.").assertExists()
        onNodeWithText("Apagar de vez").performClick()
        waitForIdle()
        assertEquals(listOf("Discord"), f.app.repo.vault.value.trash.map { it.issuer })
        assertTrue(f.app.repo.vault.value.deleted.isNotEmpty())

        onNodeWithText("Esvaziar lixeira").performClick()
        waitForIdle()
        onNodeWithText("Esvaziar a lixeira?").assertExists()
        onNodeWithText("1 conta some deste aparelho e da nuvem. Só volta com um backup.").assertExists()
        onNodeWithText("Esvaziar").performClick()
        waitForIdle()
        assertEquals(emptyList(), f.app.repo.vault.value.trash)
        onNodeWithText("A lixeira está vazia").assertExists()
        f.scope.cancel()
    }

    @Test
    fun deletingFromTheSheetAsksWithTheNameThenReturnsToTheListWithUndo() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.AccountActions(f.id("GitHub")))
        show(f)
        onNodeWithText("Excluir").performClick()
        settle()
        onNodeWithText("Excluir GitHub?").assertExists()
        onNodeWithText("A conta vai para a lixeira e deixa de gerar códigos. Você pode restaurá-la em Ajustes › Lixeira por 90 dias.").assertExists()
        onNodeWithText("Cancelar").performClick()
        waitForIdle()
        assertEquals(6, f.accounts.size)
        assertEquals(Route.Codes, f.app.route.value)

        f.open(Route.AccountActions(f.id("GitHub")))
        waitForIdle()
        onNodeWithText("Excluir").performClick()
        settle()
        onNodeWithText("Excluir").performClick()
        settle()
        assertEquals(listOf("Google", "Cloudflare", "AWS", "Bitwarden", "Discord"), f.accounts.map { it.issuer })
        assertEquals(Route.Codes, f.app.route.value)
        onNodeWithText("Conta GitHub na lixeira").assertExists()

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

        onNode(hasFieldLabel("Apelido")).performTextInput("Pessoal")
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
    fun backOnAnEditedAccountAsksBeforeDiscarding() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EditAccount(f.id("GitHub")))
        show(f)
        onNode(hasFieldLabel("Apelido")).performTextInput("Pessoal")
        onNodeWithContentDescription("Voltar").performClick()
        waitForIdle()
        onNodeWithText("Descartar o que digitou?").assertExists()
        assertEquals(Route.EditAccount(f.id("GitHub")), f.app.route.value)
        onNodeWithText("Descartar").performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun aBackgroundChangeDoesNotMakeBackAskToDiscard() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EditAccount(f.id("GitHub")))
        show(f)
        runBlocking { f.app.repo.applyMerged { v -> v.copy(accounts = v.accounts.map { if (it.issuer == "GitHub") it.copy(label = "da nuvem") else it }) } }
        waitForIdle()
        onNode(hasFieldLabel("Conta")).assertTextContains("da nuvem")
        onNodeWithContentDescription("Voltar").performClick()
        waitForIdle()
        onNodeWithText("Descartar o que digitou?").assertDoesNotExist()
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun anEmptyServiceNameTurnsSaveOffAndSaysWhy() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EditAccount(f.id("GitHub")))
        show(f)
        onNode(hasFieldLabel("Serviço")).performTextReplacement("")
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
        settle()
        assertTrue(f.accounts.none { it.issuer == "GitHub" })
        assertEquals(listOf(Route.Codes), f.app.stack.value)
        capture("account-4-5-deleted")
        f.scope.cancel()
    }

    @Test
    fun anAccountWithAnInvalidSecretCanBeRenamedAndDeleted() = runComposeUiTest {
        val broken = Account("bad", "DigitalOcean", "sidney@sidroberto.dev", null, "1!?", HashAlgorithm.SHA1, 6, 30, null, 1L)
        val f = Fixture(seed = emptyList(), broken = broken)
        f.open(Route.EditAccount("bad"))
        show(f)
        onNodeWithText("Editar conta").assertExists()
        onNode(hasFieldLabel("Apelido")).performTextInput("x")
        waitForIdle()
        onNodeWithText("Salvar").performClick()
        waitForIdle()
        assertEquals("x", f.accounts.single().nickname)
        assertEquals("1!?", f.accounts.single().secretBase32)
        assertEquals(Route.Codes, f.app.route.value)

        f.open(Route.EditAccount("bad"))
        waitForIdle()
        onNodeWithText("Excluir conta").performClick()
        waitForIdle()
        onNodeWithText("Excluir").performClick()
        settle()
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
    fun theDevicePinScreenOnOldAndroidDoesNotRelockTheAppAtLockAfterImmediately() = runComposeUiTest {
        val f = Fixture()
        runBlocking { f.app.repo.updateSettings { it.copy(lockAfterSeconds = 0) } }
        f.platform.biometric.hold = true
        f.open(Route.ShowSecret(f.id("GitHub")))
        show(f)
        waitForIdle()
        // API 26-29: the PIN is another Activity, which takes the app out of view and brings it back mid-prompt.
        f.visible.value = false
        f.time += 1.seconds
        f.visible.value = true
        waitForIdle()
        assertEquals(Route.ShowSecret(f.id("GitHub")), f.app.route.value)

        f.platform.biometric.complete(AuthResult.Success)
        waitForIdle()
        onNodeWithText("Segredo (Base32)").assertExists()
        f.scope.cancel()
    }

    @Test
    fun aDeviceWithoutAScreenLockExplainsWhyTheSecretIsNotShown() = runComposeUiTest {
        val f = Fixture()
        f.platform.biometric.result = AuthResult.NoDeviceCredential
        f.open(Route.ShowSecret(f.id("GitHub")))
        show(f)
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        onNodeWithText("Configure um bloqueio de tela para ver a chave.").assertExists()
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
        onNodeWithText("Desbloqueado. A tela fecha sozinha.").assertExists()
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
        runBlocking { f.app.repo.updateSettings { it.copy(blockScreenshots = false) } }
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
        runBlocking { f.app.repo.updateSettings { it.copy(blockScreenshots = false) } }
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
        onNodeWithText("Arraste pela alça ou use as setas. Códigos ficam ocultos.").assertExists()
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
    fun eachRowHasVisibleMoveUpAndDownButtonsThatReorder() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.Reorder)
        show(f)
        waitForIdle()
        onAllNodesWithContentDescription("Mover para baixo")[0].performClick()
        waitForIdle()
        assertEquals(listOf("Google", "GitHub", "Cloudflare", "AWS", "Bitwarden", "Discord"), f.accounts.map { it.issuer })
        onAllNodesWithContentDescription("Mover para cima")[1].performClick()
        waitForIdle()
        assertEquals("GitHub", f.accounts.first().issuer)
        f.scope.cancel()
    }

    private fun grouped(): Triple<Fixture, String, String> {
        val f = Fixture(listOf("GitHub" to "sidneyroberto9", "Google" to "sidney@gmail.com", "Cloudflare" to "sidney@sidroberto.dev", "AWS" to "root"))
        f.group("Pessoal", f.id("GitHub"), f.id("Cloudflare"))
        return Triple(f, f.id("GitHub"), f.id("Cloudflare"))
    }

    @Test
    fun reorderShowsTheBlocksInTheOrderTheCodesListShows() = runComposeUiTest {
        val (f, _, _) = grouped()
        f.open(Route.Reorder)
        show(f)
        waitForIdle()
        onNodeWithText("Pessoal").assertExists()
        assertEquals(listOf("GitHub", "Cloudflare", "Google", "AWS"), rowTitles())
        val position = SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
        onAllNodesWithTag("reorder-row")[0].assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "posição 1 de 2"))
        onAllNodesWithTag("reorder-row")[1].assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "posição 2 de 2"))
        onAllNodesWithTag("reorder-row")[2].assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "posição 1 de 2"))
        onAllNodesWithTag("reorder-row")[3].assert(position)
        capture("account-4-4-reorder-groups")
        f.scope.cancel()
    }

    @Test
    fun theMoveActionsStopAtTheEdgesOfTheirBlock() = runComposeUiTest {
        val (f, _, _) = grouped()
        f.open(Route.Reorder)
        show(f)
        waitForIdle()
        val rows = onAllNodesWithTag("reorder-row")
        assertEquals(listOf("Mover para baixo"), rows[0].actionLabels())
        assertEquals(listOf("Mover para cima"), rows[1].actionLabels())
        assertEquals(listOf("Mover para baixo"), rows[2].actionLabels())
        assertEquals(listOf("Mover para cima"), rows[3].actionLabels())
        f.scope.cancel()
    }

    @Test
    fun movingInsideAGroupIsSavedAndTheCodesListShowsIt() = runComposeUiTest {
        val (f, github, cloudflare) = grouped()
        f.open(Route.Reorder)
        show(f)
        waitForIdle()
        handles()[1].performTouchInput {
            down(center)
            moveBy(Offset(0f, -100f))
            moveBy(Offset(0f, -100f))
            up()
        }
        waitForIdle()
        assertEquals(listOf("Cloudflare", "GitHub", "Google", "AWS"), rowTitles())
        val shown = f.app.codes.items.value.filterIsInstance<dev.sid.klefki.ui.screens.codes.CodesItem.Row>().map { it.account.id }
        assertEquals(listOf(cloudflare, github), shown.take(2))

        runOnUiThread { onAllNodesWithTag("reorder-row")[0].fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Mover para baixo" }.action() }
        waitForIdle()
        assertEquals(listOf("GitHub", "Cloudflare", "Google", "AWS"), rowTitles())
        f.scope.cancel()
    }

    @Test
    fun draggingNeverLeavesTheBlock() = runComposeUiTest {
        val (f, github, cloudflare) = grouped()
        val groupOf = f.accounts.associate { it.id to it.groupId }
        f.open(Route.Reorder)
        show(f)
        waitForIdle()
        handles()[0].performTouchInput {
            down(center)
            moveBy(Offset(0f, -200f))
            moveBy(Offset(0f, -200f))
            up()
        }
        waitForIdle()
        assertEquals(listOf("GitHub", "Cloudflare", "Google", "AWS"), rowTitles())

        handles()[0].performTouchInput {
            down(center)
            for (i in 1..6) moveBy(Offset(0f, 150f))
            up()
        }
        waitForIdle()
        assertEquals(listOf("Cloudflare", "GitHub", "Google", "AWS"), rowTitles())
        assertEquals(listOf("Google", "Cloudflare", "GitHub", "AWS"), f.accounts.map { it.issuer })
        assertEquals(groupOf, f.accounts.associate { it.id to it.groupId })
        assertEquals(setOf(github, cloudflare), f.accounts.filter { it.groupId != null }.mapTo(HashSet()) { it.id })
        f.scope.cancel()
    }

    @Test
    fun theReorderHandleIsAtLeast48dpSquare() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.Reorder)
        show(f)
        waitForIdle()
        handles()[0].assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        f.scope.cancel()
    }

    @Test
    fun aMoveThatCannotBeSavedSaysSoInsteadOfFailingSilently() = runComposeUiTest {
        val (f, _, _) = grouped()
        f.open(Route.Reorder)
        show(f)
        waitForIdle()
        f.platform.secureStore.failWrites = true
        runOnUiThread { onAllNodesWithTag("reorder-row")[0].fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Mover para baixo" }.action() }
        waitForIdle()
        onNodeWithText("Não foi possível mover a conta.").assertExists()
        assertEquals(listOf("GitHub", "Cloudflare", "Google", "AWS"), rowTitles())

        handles()[0].performTouchInput {
            down(center)
            moveBy(Offset(0f, 100f))
            moveBy(Offset(0f, 100f))
            up()
        }
        waitForIdle()
        onNodeWithText("Não foi possível mover a conta.").assertExists()
        assertEquals(listOf("GitHub", "Cloudflare", "Google", "AWS"), rowTitles())
        f.scope.cancel()
    }

    @Test
    fun aGroupMoveThatCannotBeSavedShowsTheErrorOnTheList() = runComposeUiTest {
        val (f, _, _) = grouped()
        f.open(Route.AccountActions(f.id("Google")))
        show(f)
        waitForIdle()
        f.platform.secureStore.failWrites = true
        onNodeWithText("Mover para grupo").performClick()
        waitForIdle()
        onAllNodesWithText("Pessoal").onLast().performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        onNodeWithText("Não foi possível mover a conta.").assertExists()
        assertNull(f.accounts.first { it.issuer == "Google" }.groupId)
        f.scope.cancel()
    }

    @Test
    fun aNewGroupFromTheAccountMenuStartsWithThatAccountSelected() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.AccountActions(f.id("Google")))
        show(f)
        waitForIdle()
        onNodeWithText("Mover para grupo").performClick()
        waitForIdle()
        onNodeWithText("Novo grupo").performClick()
        waitForIdle()
        assertEquals(Route.CreateGroup(null, f.id("Google")), f.app.route.value)
        assertEquals(listOf(Route.Codes, Route.CreateGroup(null, f.id("Google"))), f.app.stack.value)
        onNode(hasSetTextAction()).performTextInput("Pessoal")
        waitForIdle()
        onNodeWithText("Criar grupo · 1 conta").performClick()
        waitForIdle()
        val group = f.app.repo.vault.value.groups.single()
        assertEquals(listOf("Google"), f.accounts.filter { it.groupId == group.id }.map { it.issuer })
        f.scope.cancel()
    }

    @Test
    fun theDeletedSnackbarLeavesWithAnExitAnimation() = runComposeUiTest {
        val f = Fixture()
        show(f, reduceMotion = false)
        waitForIdle()
        mainClock.autoAdvance = false
        runBlocking { f.app.account.delete(f.id("GitHub")) }
        mainClock.advanceTimeBy(50)
        onNodeWithText("Conta GitHub na lixeira").assertExists()
        mainClock.advanceTimeBy(8_000)
        onNodeWithText("Conta GitHub na lixeira").assertExists()
        mainClock.advanceTimeBy(600)
        onAllNodesWithText("Conta GitHub na lixeira").assertCountEquals(0)
        f.scope.cancel()
    }

    // Com um serviço de acessibilidade que pede mais tempo, o Desfazer fica pelo tempo que o sistema recomenda.
    @Test
    fun theUndoSnackbarStaysAsLongAsAccessibilityRecommends() = runComposeUiTest {
        val f = Fixture(platform = FakePlatform(accessibleTimeout = { it * 3 }))
        show(f, reduceMotion = false)
        waitForIdle()
        mainClock.autoAdvance = false
        runBlocking { f.app.account.delete(f.id("GitHub")) }
        mainClock.advanceTimeBy(50)
        mainClock.advanceTimeBy(8_600)
        onNodeWithText("Conta GitHub na lixeira").assertExists()
        mainClock.advanceTimeBy(15_500)
        onNodeWithText("Conta GitHub na lixeira").assertExists()
        mainClock.advanceTimeBy(600)
        onAllNodesWithText("Conta GitHub na lixeira").assertCountEquals(0)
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

    @Test
    fun editAccountListsLinkedSitesAndRemovesOne() = runComposeUiTest {
        val f = Fixture()
        val id = f.id("GitHub")
        runBlocking {
            f.app.repo.addSite(id, "https://github.com")
            f.app.repo.addSite(id, "http://intranet.local:8080")
        }
        f.open(Route.EditAccount(id))
        show(f)
        onNodeWithText("Sites").assertExists()
        onNodeWithText("github.com").assertExists()
        onNodeWithText("http://intranet.local:8080").assertExists()
        capture("account-4-2-edit-sites")

        onNodeWithContentDescription("Remover github.com").performClick()
        waitForIdle()
        onNodeWithText("github.com").assertDoesNotExist()
        assertEquals(listOf("http://intranet.local:8080"), f.accounts.first { it.id == id }.sites)
        onNodeWithText("Salvar").assertIsNotEnabled()
        f.scope.cancel()
    }

    @Test
    fun editAccountHasNoSitesSectionWhenEmpty() = runComposeUiTest {
        val f = Fixture()
        f.open(Route.EditAccount(f.id("GitHub")))
        show(f)
        onNodeWithText("Editar conta").assertExists()
        onNodeWithText("Sites").assertDoesNotExist()
        f.scope.cancel()
    }

    @Test
    fun aLongLinkedHostIsShownWhole() = runComposeUiTest {
        val f = Fixture()
        val id = f.id("GitHub")
        val origin = "https://github.com." + "login-verificacao-seguranca-".repeat(6) + "evil.com"
        runBlocking { f.app.repo.addSite(id, origin) }
        f.open(Route.EditAccount(id))
        show(f)
        val node = onNodeWithText(origin.removePrefix("https://")).fetchSemanticsNode()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        assertTrue(!layouts.single().hasVisualOverflow, "o endereço inteiro aparece, sem reticências")
        f.scope.cancel()
    }
}
