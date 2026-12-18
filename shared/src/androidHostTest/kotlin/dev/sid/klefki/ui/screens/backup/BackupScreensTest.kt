package dev.sid.klefki.ui.screens.backup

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
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CompletableDeferred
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

private const val PASSWORD = "uma-senha-longa-1"

private fun parsed(issuer: String, label: String) =
    ParsedAccount(issuer, label, TotpParams(Base32.decode(Base32.encode((issuer + label).encodeToByteArray()))))

// 52_367 s = 14:32:47 de 1970-01-01 em UTC.
internal class Fixture(start: Route, accounts: List<Pair<String, String>> = emptyList(), platform: FakePlatform = FakePlatform()) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val platform = platform
    val app = AppState(platform, { 52_367L }, scope, start = Route.Codes)

    init {
        app.push(start)
        runBlocking {
            app.repo.load()
            accounts.forEach { (i, l) -> app.repo.add(parsed(i, l)) }
        }
    }

    val settings get() = app.repo.vault.value.settings
}

// Barra de status (24dp) e área de gestos (52dp) não existem no Robolectric; os espaçadores fazem a captura bater com o frame.
@Composable
internal fun Phone(content: @Composable () -> Unit) {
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
internal fun ComposeUiTest.has(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.waitForText(text: String) = waitUntil(timeoutMillis = 30_000) { has(text) }

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class ExportScreenTest {
    private val twelve = (1..12).map { "Serviço $it" to "conta" }

    private fun ComposeUiTest.show(f: Fixture) {
        setContent { Phone { AppRoutes(f.app) } }
        waitForIdle()
    }

    private fun ComposeUiTest.type(password: String, confirm: String) {
        onNode(hasFieldLabel("Senha")).performTextInput(password)
        onNode(hasFieldLabel("Confirmar senha")).performTextInput(confirm)
        waitForIdle()
    }

    @Test
    fun showsTheFormOfFrame62() = runComposeUiTest {
        val f = Fixture(Route.ExportBackup, twelve)
        show(f)
        type("uma-senha-longa", "uma-senha-longa")
        listOf(
            "Exportar backup", "Sem a senha, o backup não abre. Não há como recuperá-la.", "Senha", "12 caracteres ou mais",
            "Senha forte", "Confirmar senha", "Exportar 12 contas", "Será salvo como klefki-1970-01-01.totp",
        ).forEach { onNodeWithText(it).assertExists() }
        capture("backup-6-2")
        f.scope.cancel()
    }

    @Test
    fun differentPasswordsBlockExportWithTheReasonOnTheField() = runComposeUiTest {
        val f = Fixture(Route.ExportBackup, twelve)
        show(f)
        type(PASSWORD, "uma-senha-longa-2")
        onNodeWithText("As senhas não conferem. Repita a mesma senha.").assertExists()
        onNodeWithText("Exportar 12 contas").assertIsNotEnabled()
        capture("backup-6-4-mismatch")
        f.scope.cancel()
    }

    @Test
    fun aShortPasswordKeepsExportOffAndSaysHowFarItIs() = runComposeUiTest {
        val f = Fixture(Route.ExportBackup, twelve)
        show(f)
        type("12345678", "12345678")
        onNodeWithText("8 de 12 caracteres").assertExists()
        onNodeWithText("Exportar 12 contas").assertIsNotEnabled()
        capture("backup-6-4-short")
        f.scope.cancel()
    }

    @Test
    fun exportingShowsProgressAndCancelGoesBackToTheForm() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        val f = Fixture(Route.ExportBackup, twelve, FakePlatform().also { it.files.gate = gate })
        show(f)
        type(PASSWORD, PASSWORD)
        onNodeWithText("Exportar 12 contas").performClick()
        waitForText("Cifrando contas")
        listOf("Exportando", "Cancelar").forEach { onNodeWithText(it).assertExists() }
        capture("backup-6-4-exporting")

        onNodeWithText("Cancelar").performClick()
        waitForText("Exportar 12 contas")
        assertTrue(f.platform.files.saved.isEmpty())
        assertNull(f.settings.lastBackupAt)
        f.scope.cancel()
    }

    @Test
    fun savedShowsTheFileAndConcluirLeaves() = runComposeUiTest {
        val f = Fixture(Route.ExportBackup, twelve)
        show(f)
        type(PASSWORD, PASSWORD)
        onNodeWithText("Exportar 12 contas").performClick()
        waitForText("Backup salvo")
        listOf(
            "Arquivo", "klefki-1970-01-01.totp", "Contas", "12", "Cifra", "AES-256", "Tamanho",
            "Guarde a senha fora do app. Sem ela este arquivo não abre.",
        ).forEach { onNodeWithText(it).assertExists() }
        assertEquals(12, f.settings.lastBackupAccounts)
        capture("backup-6-4-saved")

        onNodeWithText("Concluir").performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun aFailedSaveShowsTheReasonAndTryingAgainWorks() = runComposeUiTest {
        val f = Fixture(Route.ExportBackup, twelve)
        f.platform.files.saveError = java.io.IOException("sem espaço")
        show(f)
        type(PASSWORD, PASSWORD)
        onNodeWithText("Exportar 12 contas").performClick()
        waitForText("Tentar de novo")
        onNodeWithText("Não foi possível salvar o backup. Confira o espaço do aparelho e tente de novo.").assertExists()
        capture("backup-6-4-failed")

        f.platform.files.saveError = null
        onNodeWithText("Tentar de novo").performClick()
        waitForText("Backup salvo")
        f.scope.cancel()
    }
}
