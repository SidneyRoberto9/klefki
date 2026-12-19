package dev.sid.klefki.ui.screens.codes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Vault
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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

private val SECRET = Base32.encode("12345678901234567890".encodeToByteArray())

// 12 s dentro da janela de 30 s e de 60 s: 18 s e 48 s restantes. 86 s: 4 s restantes nos de 30 s.
private const val NORMAL = 12L
private const val EXPIRING = 86L

private val SERVICES = listOf(
    "GitHub" to "sidneyroberto9",
    "Google" to "sidney.roberto.cavalcante.dev@gmail.com",
    "Cloudflare" to "sidney@sidroberto.dev",
    "AWS" to "root",
    "DigitalOcean" to "sidney@sidroberto.dev",
    "Tailscale" to "sidney@sidroberto.dev",
    "npm" to "sidneyroberto9",
)

// O lembrete de backup tem testes próprios: sem [reminder] ele já vem dispensado e não ocupa a tela.
private class Fixture(accounts: List<Pair<String, String>>, now: Long, android13: Boolean = true, reminder: Boolean = false) {
    var now = now
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val platform = FakePlatform(isAndroid13OrNewer = android13).also { if (!reminder) it.localPrefs.putLong(BACKUP_REMINDER_KEY, 12L) }
    val app = AppState(platform, { this.now }, scope, start = Route.Codes)

    init {
        runBlocking {
            app.repo.load()
            accounts.forEach { (issuer, label) ->
                val long = issuer == "npm"
                val period = if (issuer == "DigitalOcean") 60 else 30
                app.repo.add(ParsedAccount(issuer, label, TotpParams(Base32.decode(SECRET), digits = if (long) 8 else 6, periodSeconds = period)))
            }
        }
    }
}

// A barra de status do telefone (24dp) e a área de gestos (52dp) não existem no Robolectric; os espaçadores
// fazem a captura bater com o frame.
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
class CodesScreenTest {
    @Test
    fun emptyVaultShowsFirstRunStateAndAddOpensTheChoice() = runComposeUiTest {
        val f = Fixture(emptyList(), NORMAL)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        onNodeWithText("Nenhuma conta ainda").assertExists()
        onNodeWithText("Importar backup").assertExists()
        capture("codes-1-3-first-run")
        onNodeWithText("Adicionar conta").performClick()
        assertEquals(Route.AddChoice, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun listCaptureAndRowTapCopies() = runComposeUiTest {
        val f = Fixture(SERVICES, NORMAL)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        onNodeWithText("Códigos").assertExists()
        assertEquals(SERVICES.size, onAllNodesWithTag("account-row").fetchSemanticsNodes().size)
        capture("codes-1-1-default")
        f.scope.cancel()
    }

    @Test
    fun theRowTimerFollowsTheClockEachSecond() = runComposeUiTest {
        val f = Fixture(listOf("GitHub" to "sid"), NORMAL)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        waitForIdle()
        onNodeWithText("18 s").assertExists()

        f.now = NORMAL + 1
        waitUntil(timeoutMillis = 3_000) { onAllNodesWithText("17 s").fetchSemanticsNodes().isNotEmpty() }
        f.scope.cancel()
    }

    @Test
    fun backupReminderOffersBackupAndDismissingHidesIt() = runComposeUiTest {
        val f = Fixture(SERVICES, NORMAL, reminder = true)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        waitForIdle()
        onNodeWithText("Suas contas estão só neste aparelho. Ative a nuvem ou salve um backup para não perdê-las.").assertExists()
        onNodeWithText("Fazer backup").performClick()
        assertEquals(Route.ExportBackup, f.app.route.value)
        onNodeWithContentDescription("Dispensar aviso").performClick()
        waitForIdle()
        onNodeWithText("Fazer backup").assertDoesNotExist()
        f.scope.cancel()
    }

    @Test
    fun clockBannerShowsWhenTheNetworkOffsetIsFortySeconds() = runComposeUiTest {
        val f = Fixture(SERVICES, NORMAL)
        f.platform.networkTime.offset = 40
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        waitForIdle()
        onNodeWithText("O relógio do aparelho está atrasado em 40 s. Os códigos podem ser recusados.").assertExists()
        onNodeWithText("Ajustar").performClick()
        assertEquals(1, f.platform.clockSettings.opened)
        onNodeWithContentDescription("Dispensar aviso").performClick()
        waitForIdle()
        onNodeWithText("Ajustar").assertDoesNotExist()
        f.scope.cancel()
    }

    @Test
    fun searchFiltersFocusesTheFieldAndShowsTheCount() = runComposeUiTest {
        val f = Fixture(SERVICES, NORMAL)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        onNodeWithContentDescription("Buscar").performClick()
        onNode(hasSetTextAction()).assertIsFocused()
        f.app.codes.query.value = "cl"
        waitForIdle()
        onNodeWithText("1 conta").assertExists()
        assertEquals(1, onAllNodesWithTag("account-row").fetchSemanticsNodes().size)
        // O trecho que casou com a busca vai sublinhado (frame 1.2).
        val title = onNodeWithText("Cloudflare").fetchSemanticsNode().config[SemanticsProperties.Text].first()
        assertEquals(listOf(0 to 2), title.spanStyles.filter { it.item.textDecoration == TextDecoration.Underline }.map { it.start to it.end })
        capture("codes-1-2-search")
        f.app.codes.query.value = "xyz"
        waitForIdle()
        onNodeWithText("Nenhuma conta com “xyz”").assertExists()
        capture("codes-1-4-no-results")
        f.scope.cancel()
    }

    @Test
    fun statesCaptures() {
        runComposeUiTest {
            val f = Fixture(SERVICES, EXPIRING)
            setContent { Phone { CodesScreen(f.app.codes, f.app) } }
            capture("codes-1-4-expiring")
            f.scope.cancel()
        }
        runComposeUiTest {
            val f = Fixture(SERVICES, NORMAL)
            setContent { Phone { CodesScreen(f.app.codes, f.app) } }
            onNodeWithText("Google").performClick()
            assertEquals(1, f.platform.clipboard.copied.size)
            capture("codes-1-4-copied")
            f.scope.cancel()
        }
        runComposeUiTest {
            val f = Fixture(SERVICES + (1..23).map { "Serviço $it" to "conta$it@exemplo.com" }, NORMAL)
            setContent { Phone { CodesScreen(f.app.codes, f.app) } }
            onNodeWithTag("codes-list").performScrollToIndex(12)
            waitForIdle()
            capture("codes-1-4-scrolled-many")
            f.scope.cancel()
        }
    }

    @Test
    fun searchSurvivesLeavingAndReturningToTheScreen() = runComposeUiTest {
        val f = Fixture(SERVICES, NORMAL)
        setContent {
            Phone {
                val route by f.app.route.collectAsState()
                if (route == Route.Codes) CodesScreen(f.app.codes, f.app)
            }
        }
        onNodeWithContentDescription("Buscar").performClick()
        f.app.codes.query.value = "github"
        waitForIdle()
        onNodeWithText("1 conta").assertExists()

        f.app.push(Route.Settings)
        waitForIdle()
        onNodeWithText("1 conta").assertDoesNotExist()
        f.app.pop()
        waitForIdle()

        onNodeWithText("1 conta").assertExists()
        onNode(hasSetTextAction()).assertTextEquals("Buscar conta", "github")
        assertEquals(1, onAllNodesWithTag("account-row").fetchSemanticsNodes().size)
        f.scope.cancel()
    }

    @Test
    fun copiedSnackbarShowsWhileSearchingBeforeAndroid13() = runComposeUiTest {
        val f = Fixture(SERVICES, NORMAL, android13 = false)
        setContent { Phone { CodesScreen(f.app.codes, f.app) } }
        onNodeWithContentDescription("Buscar").performClick()
        f.app.codes.query.value = "github"
        waitForIdle()
        onNodeWithTag("account-row").performClick()
        waitForIdle()
        onNodeWithText("Código copiado").assertExists()
        f.scope.cancel()
    }

    @Test
    fun accountWithAnInvalidSecretShowsItsRowWithoutCodeAndNeverCopies() = runComposeUiTest {
        val broken = Account("bad", "DigitalOcean", "sidney@sidroberto.dev", null, "1!?", HashAlgorithm.SHA1, 6, 30, null, 1L)
        val platform = FakePlatform()
        platform.secureStore.bytes = VaultCodec.encode(Vault(accounts = listOf(broken)))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val app = AppState(platform, { NORMAL }, scope, start = Route.Codes)
        runBlocking { app.repo.load() }
        setContent { Phone { CodesScreen(app.codes, app) } }

        onNodeWithText("DigitalOcean").assertExists()
        onNodeWithText("Segredo inválido").assertExists()
        onNodeWithText("Toque para editar a conta").assertExists()
        capture("codes-1-4-invalid")

        onNodeWithTag("account-row").performClick()
        assertEquals(emptyList(), platform.clipboard.copied)
        assertEquals(Route.EditAccount("bad"), app.route.value)
        scope.cancel()
    }
}
