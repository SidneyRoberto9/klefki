package dev.sid.klefki.ui.screens.request

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.Vault
import dev.sid.klefki.pairing.DomainMatch
import dev.sid.klefki.pairing.Messages
import dev.sid.klefki.pairing.PairingCrypto
import dev.sid.klefki.pairing.RelayClient
import dev.sid.klefki.pairing.RequestHandler
import dev.sid.klefki.pairing.RequestMsg
import dev.sid.klefki.pairing.ResponseMsg
import dev.sid.klefki.pairing.Slot
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.ui.AppState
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
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.io.encoding.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val NOW_SECONDS = 1_700_000_020L // 10 s depois da virada de um período de 30 s
private const val NOW = NOW_SECONDS * 1_000
private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
private val KEY = ByteArray(32) { it.toByte() }
private val NOTEBOOK = Computer("nAAAAAAAAAAAAAAAAAAAAA", "Notebook · Chrome", "http://relay", b64u.encode(KEY), NOW - 60_000)

private fun account(id: String, issuer: String, label: String) =
    Account(id, issuer, label, null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 0)

private val ACCOUNTS = listOf(
    account("gh", "GitHub", "sidneyroberto9"),
    account("g1", "Google", "sidney@gmail.com"),
    account("g2", "Google", "sidney.roberto.dev@gmail.com"),
    account("g3", "Google", "sidney@sidroberto.dev"),
    account("g4", "Google", "contato@sidroberto.dev"),
    account("g5", "Google", "sidney@trabalho.dev"),
    account("cf", "Cloudflare", "sidney@sidroberto.dev"),
    account("aws", "AWS", "root"),
    account("do", "DigitalOcean", "sidney@sidroberto.dev"),
    account("fly", "Fly", "sidney"),
)

// O put do código espera o portão: "Enviando…" fica na tela pelo tempo que o teste quiser.
private class GatedRelay(private val inner: RelayClient, val gate: CompletableDeferred<Unit>) : RelayClient by inner {
    override suspend fun put(relay: String, channel: String, slot: Slot, blob: String) {
        gate.await()
        inner.put(relay, channel, slot, blob)
    }
}

private class Fixture(
    origin: String,
    sentAgoMillis: Long = 1_000,
    choices: Map<String, String> = emptyMap(),
    gated: Boolean = false,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val platform = FakePlatform()
    val gate = CompletableDeferred<Unit>()
    val app = AppState(platform, { NOW_SECONDS }, scope, start = Route.Codes)
    val state: RequestState

    init {
        runBlocking {
            app.repo.load()
            app.repo.restore(Vault(accounts = ACCOUNTS, siteChoices = choices.mapKeys { DomainMatch.choiceKey(NOTEBOOK.channel, it.key) }))
            app.repo.addComputer(NOTEBOOK)
            val json = Messages.json.encodeToString(RequestMsg.serializer(), RequestMsg("req", "i1", origin, NOW - sentAgoMillis))
            platform.relay.slots[NOTEBOOK.channel to Slot.REQ] = PairingCrypto.seal(KEY, NOTEBOOK.channel, Slot.REQ, json)
        }
        val relay = if (gated) GatedRelay(platform.relay, gate) else platform.relay
        // "Enviado" fica até o teste fechar (o prazo de 1,2 s é do RequestStateTest).
        state = RequestState(app.repo, RequestHandler(app.repo, relay, { NOW }), scope, { NOW }, sentMillis = Long.MAX_VALUE / 4)
        state.check()
    }

    fun response(): ResponseMsg? = runBlocking {
        val blob = platform.relay.slots[NOTEBOOK.channel to Slot.RES] ?: return@runBlocking null
        Messages.json.decodeFromString(ResponseMsg.serializer(), PairingCrypto.open(KEY, NOTEBOOK.channel, Slot.RES, blob))
    }
}

// Barra de status (24dp) e área de gestos (52dp) não existem no Robolectric; os espaçadores fazem a captura bater com o frame.
@Composable
private fun Phone(f: Fixture) {
    CompositionLocalProvider(LocalReduceMotion provides true) {
        KlefkiTheme {
            Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
                Box(Modifier.height(24.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    CodesScreen(f.app.codes, f.app)
                    RequestSheet(f.state)
                }
                Box(Modifier.height(52.dp))
            }
        }
    }
}

// A lista fica atrás da folha, com as mesmas contas: só o que não é linha da lista é da folha.
private fun androidx.compose.ui.test.ComposeUiTest.inSheet(text: String) = onNode(hasText(text) and !hasTestTag("account-row"))

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class RequestSheetTest {
    private fun androidx.compose.ui.test.ComposeUiTest.show(f: Fixture) {
        setContent { Phone(f) }
        waitForIdle()
    }

    @Test
    fun aNewSiteWithOneAccountAsksFirstAndTheTapSendsAndShowsSentFrame82() = runComposeUiTest {
        val f = Fixture("https://github.com")
        show(f)
        listOf("Pedido do computador", "github.com", "Notebook · Chrome · agora", "GitHub", "sidneyroberto9", "Enviar", "Cancelar")
            .forEach { inSheet(it).assertExists() }
        assertNull(f.response(), "o código só sai com o toque")
        capture("request-confirm")

        inSheet("Enviar").performClick()
        waitForIdle()
        inSheet("Enviado").assertExists()
        inSheet("O código está no campo de github.com.").assertExists()
        assertEquals("code", f.response()?.t)
        assertEquals(mapOf(DomainMatch.choiceKey(NOTEBOOK.channel, "https://github.com") to "gh"), f.app.repo.vault.value.siteChoices)
        capture("request-8-2-sent")
        f.scope.cancel()
    }

    @Test
    fun sentAndSendingStatusesAreLiveRegions() = runComposeUiTest {
        val f = Fixture("https://github.com")
        show(f)
        inSheet("Enviar").performClick()
        waitForIdle()
        inSheet("Enviado").assertExists()
        onNode(hasText("Enviado") and !hasTestTag("account-row")).fetchSemanticsNode().config
            .let { assertEquals(androidx.compose.ui.semantics.LiveRegionMode.Polite, it[androidx.compose.ui.semantics.SemanticsProperties.LiveRegion]) }
        f.scope.cancel()
    }

    @Test
    fun sendingShowsTheAccountAndProgressFrame81() = runComposeUiTest {
        val f = Fixture("https://github.com", choices = mapOf("https://github.com" to "gh"), gated = true)
        show(f)
        listOf("github.com", "GitHub", "Enviando para o Notebook…", "Cancelar").forEach { inSheet(it).assertExists() }
        assertFalse(f.state.ui.value is Sent)
        capture("request-8-1-sending")

        inSheet("Cancelar").performClick()
        waitForIdle()
        assertNull(f.state.ui.value)
        f.scope.cancel()
    }

    @Test
    fun severalAccountsAreListedWithTheLastUsedMarkedFrame83() = runComposeUiTest {
        val f = Fixture("https://accounts.google.com", choices = mapOf("https://accounts.google.com" to "g1"))
        show(f)
        listOf(
            "accounts.google.com", "5 contas do Google. Toque na que vai entrar.", "sidney@gmail.com · última usada",
            "sidney.roberto.dev@gmail.com", "sidney@sidroberto.dev", "contato@sidroberto.dev", "sidney@trabalho.dev", "Cancelar",
        ).forEach { inSheet(it).assertExists() }
        capture("request-8-3-pick")

        inSheet("contato@sidroberto.dev").performClick()
        waitForIdle()
        inSheet("Enviado").assertExists()
        assertEquals(mapOf(DomainMatch.choiceKey(NOTEBOOK.channel, "https://accounts.google.com") to "g4"), f.app.repo.vault.value.siteChoices)
        f.scope.cancel()
    }

    @Test
    fun aSiteWithoutAnAccountOffersToIgnoreFrame84() = runComposeUiTest {
        val f = Fixture("https://githhub-login.co")
        show(f)
        listOf(
            "githhub-login.co", "Nenhuma conta para githhub-login.co. Se você não abriu esse site, ignore.",
            "Ignorar pedido", "Escolher conta mesmo assim",
        ).forEach { inSheet(it).assertExists() }
        capture("request-8-4-nomatch")

        inSheet("Escolher conta mesmo assim").performClick()
        waitForIdle()
        inSheet("10 contas. Toque na que vai entrar.").assertExists()
        f.scope.cancel()
    }

    @Test
    fun ignoringTellsTheComputerAndClosesTheSheet() = runComposeUiTest {
        val f = Fixture("https://githhub-login.co")
        show(f)
        inSheet("Ignorar pedido").performClick()
        waitForIdle()
        assertNull(f.state.ui.value)
        assertEquals("nomatch", f.response()?.r)
        f.scope.cancel()
    }

    @Test
    fun anExpiredRequestSaysSoFrame85() = runComposeUiTest {
        val f = Fixture("https://github.com", sentAgoMillis = 120_000)
        show(f)
        listOf("github.com", "Notebook · Chrome · há 2 min", "Pedido expirou", "Peça de novo no computador.", "Ok")
            .forEach { inSheet(it).assertExists() }
        assertEquals("expired", f.response()?.r)
        capture("request-8-5-expired")

        inSheet("Ok").performClick()
        waitForIdle()
        assertNull(f.state.ui.value)
        f.scope.cancel()
    }

    @Test
    fun theSheetShowsTheFullHostOfTheOriginNeverTheRegistrableDomain() = runComposeUiTest {
        val f = Fixture("https://evil.fly.dev:8443")
        show(f)
        listOf("evil.fly.dev:8443", "Confira se este endereço é o do site que você abriu.").forEach { inSheet(it).assertExists() }
        inSheet("fly.dev").assertDoesNotExist()
        capture("request-confirm-shared-host")

        inSheet("Enviar").performClick()
        waitForIdle()
        inSheet("O código está no campo de evil.fly.dev:8443.").assertExists()
        f.scope.cancel()
    }

    @Test
    fun aLongDomainWrapsOverSeveralLinesAndIsNeverEllipsized() = runComposeUiTest {
        val site = "login.microsoftonline.contoso-enterprise-identity.example.com.br"
        val f = Fixture("https://$site")
        show(f)
        listOf(site, "Nenhuma conta para $site. Se você não abriu esse site, ignore.").forEach { text ->
            val layouts = mutableListOf<TextLayoutResult>()
            val node = inSheet(text).fetchSemanticsNode()
            assertNotNull(node.config[SemanticsActions.GetTextLayoutResult].action).invoke(layouts)
            val layout = layouts.single()
            assertTrue(layout.lineCount > 1, "$text cabe em uma linha")
            assertFalse(layout.hasVisualOverflow, "$text foi cortado")
            assertTrue((0 until layout.lineCount).none { layout.isLineEllipsized(it) }, "$text tem reticências")
        }
        capture("request-long-domain")
        f.scope.cancel()
    }
}
