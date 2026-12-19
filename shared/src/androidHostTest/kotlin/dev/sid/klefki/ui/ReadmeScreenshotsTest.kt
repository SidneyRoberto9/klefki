package dev.sid.klefki.ui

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
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.pairing.DomainMatch
import dev.sid.klefki.pairing.Messages
import dev.sid.klefki.pairing.PairingCrypto
import dev.sid.klefki.pairing.RelayClient
import dev.sid.klefki.pairing.RequestHandler
import dev.sid.klefki.pairing.RequestMsg
import dev.sid.klefki.pairing.Slot
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.testing.FakeBiometric
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.ui.screens.add.AddChoiceSheet
import dev.sid.klefki.ui.screens.codes.CodesScreen
import dev.sid.klefki.ui.screens.computers.PairStatus
import dev.sid.klefki.ui.screens.lock.LockScreen
import dev.sid.klefki.ui.screens.request.RequestSheet
import dev.sid.klefki.ui.screens.request.RequestState
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.io.encoding.Base64

// 40 s dentro da janela de 60 s: 20 s restantes nos períodos de 30 s e de 60 s, longe do aviso de expirando.
private const val NOW_SECONDS = 1_700_000_020L
private const val NOW = NOW_SECONDS * 1_000
private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
private val KEY = ByteArray(32) { it.toByte() }

private val NOTEBOOK = Computer("nAAAAAAAAAAAAAAAAAAAAA", "Notebook · Chrome", "http://relay", b64u.encode(KEY), NOW - 3 * 86_400_000L, NOW - 3_600_000L)
private val DESKTOP = Computer("dAAAAAAAAAAAAAAAAAAAAA", "Desktop · Firefox", "http://relay", "k", NOW - 12 * 86_400_000L, NOW - 6 * 86_400_000L)

// Cada conta tem o próprio segredo, então os códigos da lista são todos diferentes.
private fun account(id: String, issuer: String, label: String, nickname: String? = null, period: Int = 30, group: String? = null) =
    Account(id, issuer, label, nickname, Base32.encode("demo-$id-secret".encodeToByteArray()), HashAlgorithm.SHA1, 6, period, group, 0)

private fun accounts(grouped: Boolean) = listOf(
    account("gh", "GitHub", "alex"),
    account("g1", "Google", "alex@example.com", "Pessoal", group = "g".takeIf { grouped }),
    account("g2", "Google", "team@acme.dev", "Trabalho", group = "g".takeIf { grouped }),
    account("g3", "Google", "alex.costa@example.com", "Faculdade", group = "g".takeIf { grouped }),
    account("cf", "Cloudflare", "alex@example.com", group = "w".takeIf { grouped }),
    account("aws", "AWS", "root", group = "w".takeIf { grouped }),
    account("do", "DigitalOcean", "alex@example.com", period = 60, group = "w".takeIf { grouped }),
    account("pm", "Proton", "alex@example.com"),
    account("bw", "Bitwarden", "alex@example.com"),
    account("npm", "npm", "alex"),
)

// O QR v2 de protocol/vectors.json.
private const val PAIR_QR = "klefki://pair?v=1&r=https%3A%2F%2Frelay.naofoibugfoifeature.com.br&c=8CG4LEYEL87doQQu9_xZyQ&k=BOrCOvsIQyS-esAtm-ONzpD4K3uMRFdcqnkVJazKF7yWi4Psky8gsfWq5JxkD7RZB8-d6_3XQh1nnC1EZ-r9UNE&n=Chrome%20%C2%B7%20Linux&p=2"

private val GROUPS = listOf(Group("g", "Google", expanded = true), Group("w", "Trabalho", expanded = false))

private class Fixture(
    grouped: Boolean = false,
    skip: Set<String> = emptySet(),
    computers: List<Computer> = emptyList(),
    choices: Map<String, String> = emptyMap(),
    origin: String? = null,
    gated: Boolean = false,
    biometric: FakeBiometric = FakeBiometric(AuthResult.Success),
    start: Route = Route.Codes,
    trash: List<Account> = emptyList(),
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val platform = FakePlatform(biometric = biometric)
    val app = AppState(platform, { NOW_SECONDS }, scope, start = start)
    val state: RequestState

    init {
        runBlocking {
            app.repo.load()
            app.repo.restore(
                Vault(
                    accounts = accounts(grouped).filter { it.id !in skip },
                    groups = if (grouped) GROUPS else emptyList(),
                    // Com backup recente: sem o aviso "Suas contas estão só neste aparelho" por cima da lista.
                    settings = VaultSettings(groupSuggestionDismissed = true, lastBackupAt = NOW_SECONDS - 86_400),
                    trash = trash,
                    computers = computers,
                    siteChoices = choices.mapKeys { DomainMatch.choiceKey(NOTEBOOK.channel, it.key) },
                ),
            )
            if (origin != null) {
                val json = Messages.json.encodeToString(RequestMsg.serializer(), RequestMsg("req", "i1", origin, NOW - 1_000))
                platform.relay.slots[NOTEBOOK.channel to Slot.REQ] = PairingCrypto.seal(KEY, NOTEBOOK.channel, Slot.REQ, json)
            }
        }
        val relay = if (gated) GatedRelay(platform.relay, CompletableDeferred()) else platform.relay
        state = RequestState(app.repo, RequestHandler(app.repo, relay, { NOW }), scope, { NOW }, sentMillis = Long.MAX_VALUE / 4)
        if (origin != null) state.check()
    }
}

// O put do código espera um portão que nunca abre: "Enviando…" fica na tela.
private class GatedRelay(private val inner: RelayClient, val gate: CompletableDeferred<Unit>) : RelayClient by inner {
    override suspend fun put(relay: String, channel: String, slot: Slot, blob: String) {
        gate.await()
        inner.put(relay, channel, slot, blob)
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

// A lista tem que caber acima do botão Adicionar conta: as capturas da lista pulam as contas que passariam por baixo dele.
private val TALL = setOf("g2", "g3", "npm")
private val TALL_GROUPED = setOf("npm")

// Capturas limpas, com dados fictícios, para o README.
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class ReadmeScreenshotsTest {
    private fun ComposeUiTest.shoot(name: String, f: Fixture, content: @Composable () -> Unit) {
        setContent { Phone(content) }
        waitForIdle()
        capture(name)
        f.scope.cancel()
    }

    @Test
    fun codes() = runComposeUiTest {
        val f = Fixture(skip = TALL)
        shoot("readme-codes", f) { CodesScreen(f.app.codes, f.app) }
    }

    @Test
    fun groups() = runComposeUiTest {
        val f = Fixture(grouped = true, skip = TALL_GROUPED)
        shoot("readme-groups", f) { CodesScreen(f.app.codes, f.app) }
    }

    @Test
    fun request() = runComposeUiTest {
        val f = Fixture(computers = listOf(NOTEBOOK), choices = mapOf("https://github.com" to "gh"), origin = "https://github.com", gated = true)
        shoot("readme-request", f) { CodesScreen(f.app.codes, f.app); RequestSheet(f.state) }
    }

    @Test
    fun pick() = runComposeUiTest {
        val f = Fixture(computers = listOf(NOTEBOOK), origin = "https://accounts.google.com")
        shoot("readme-pick", f) { CodesScreen(f.app.codes, f.app); RequestSheet(f.state) }
    }

    @Test
    fun lock() = runComposeUiTest {
        val bio = FakeBiometric(AuthResult.Success).apply { hold = true }
        val f = Fixture(biometric = bio)
        shoot("readme-lock", f) { LockScreen(f.app) }
    }

    @Test
    fun computers() = runComposeUiTest {
        val f = Fixture(computers = listOf(DESKTOP, NOTEBOOK), start = Route.PairedComputers)
        shoot("readme-computers", f) { AppRoutes(f.app) }
    }

    @Test
    fun add() = runComposeUiTest {
        val f = Fixture()
        f.app.push(Route.AddChoice)
        shoot("readme-add", f) { CodesScreen(f.app.codes, f.app); AddChoiceSheet(f.app) }
    }

    // O código muda a cada execução: a chave do celular é nova em cada pareamento.
    @Test
    fun pair() = runComposeUiTest {
        val f = Fixture(start = Route.PairComputer)
        setContent { Phone { AppRoutes(f.app) } }
        waitForIdle()
        f.scope.launch { f.app.computers.onScan(PAIR_QR) }
        waitUntil(timeoutMillis = 5_000) { f.app.computers.status.value is PairStatus.Confirm }
        waitForIdle()
        capture("readme-pair")
        f.scope.cancel()
    }

    @Test
    fun trash() = runComposeUiTest {
        fun deleted(a: Account, days: Int) = a.copy(trashUpdatedAt = NOW_SECONDS - days * 86_400L)
        val f = Fixture(
            start = Route.Trash,
            trash = listOf(
                deleted(account("dc", "Discord", "alex"), 2),
                deleted(account("gl", "GitLab", "team@acme.dev", "Trabalho"), 19),
                deleted(account("db", "Dropbox", "alex@example.com"), 61),
            ),
        )
        shoot("readme-trash", f) { AppRoutes(f.app) }
    }
}
