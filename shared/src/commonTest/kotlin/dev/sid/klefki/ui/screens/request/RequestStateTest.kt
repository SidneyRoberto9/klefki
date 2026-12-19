package dev.sid.klefki.ui.screens.request

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.params
import dev.sid.klefki.pairing.DomainMatch
import dev.sid.klefki.pairing.Messages
import dev.sid.klefki.pairing.PairingCrypto
import dev.sid.klefki.pairing.RequestHandler
import dev.sid.klefki.pairing.RequestMsg
import dev.sid.klefki.pairing.ResponseMsg
import dev.sid.klefki.pairing.Slot
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.testing.FakeRelayClient
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.Totp
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.vault.VaultRepository
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Os carimbos das contas são os que o restore do repositório dá (relógio do teste, em segundos).
// 10 s depois da virada de um período de 30 s: o código não está perto de expirar.
private const val BASE = 1_700_000_020_000L
private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

private fun account(id: String, issuer: String, label: String) =
    Account(id, issuer, label, null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 0, updatedAt = BASE / 1_000)

private val GITHUB = account("a1", "GitHub", "sid")
private val GOOGLE_1 = account("g1", "Google", "sid@gmail.com")
private val GOOGLE_2 = account("g2", "Google", "contato@sidroberto.dev")
private val AWS = account("w1", "AWS", "root")

class RequestStateTest {
    private val key = CryptographyRandom.nextBytes(32)
    private val key2 = CryptographyRandom.nextBytes(32)
    private val notebook = Computer("c1AAAAAAAAAAAAAAAAAAAA", "Notebook · Chrome", "http://relay", b64u.encode(key), 1L)
    private val desktop = Computer("c2AAAAAAAAAAAAAAAAAAAA", "Desktop · Firefox", "http://relay", b64u.encode(key2), 1L)

    private class Env(
        val relay: FakeRelayClient,
        val repo: VaultRepository,
        val state: RequestState,
        val opened: IntArray,
        val closed: IntArray,
        val scope: TestScope,
    ) {
        val clock get() = BASE + scope.testScheduler.currentTime
        val ui get() = state.ui.value
    }

    private suspend fun TestScope.env(
        accounts: List<Account> = listOf(GITHUB, GOOGLE_1, GOOGLE_2, AWS),
        choices: Map<String, String> = emptyMap(),
        computers: List<Computer> = listOf(notebook),
        canOpen: Boolean = true,
        startAt: Long = 0L,
    ): Env {
        val relay = FakeRelayClient()
        val repo = VaultRepository(FakeSecureStore()) { BASE / 1_000 }
        repo.load()
        repo.restore(Vault(accounts = accounts, siteChoices = choices.mapKeys { DomainMatch.choiceKey(notebook.channel, it.key) }))
        computers.forEach { repo.addComputer(it) }
        val now = { BASE + startAt + testScheduler.currentTime }
        val opened = IntArray(1)
        val closed = IntArray(1)
        val state = RequestState(repo, RequestHandler(repo, relay, now), this, now, onOpen = { opened[0]++; canOpen }, onClose = { closed[0]++ })
        return Env(relay, repo, state, opened, closed, this)
    }

    private suspend fun Env.request(c: Computer, k: ByteArray, id: String, origin: String, ts: Long = BASE - 2_000) {
        val json = Messages.json.encodeToString(RequestMsg.serializer(), RequestMsg("req", id, origin, ts))
        relay.slots[c.channel to Slot.REQ] = PairingCrypto.seal(k, c.channel, Slot.REQ, json)
    }

    private suspend fun Env.response(c: Computer = notebook, k: ByteArray = key): ResponseMsg? {
        val blob = relay.slots[c.channel to Slot.RES] ?: return null
        return Messages.json.decodeFromString(ResponseMsg.serializer(), PairingCrypto.open(k, c.channel, Slot.RES, blob))
    }

    private fun saved(vararg choices: Pair<String, String>) = choices.toMap().mapKeys { DomainMatch.choiceKey(notebook.channel, it.key) }

    private fun codeOf(a: Account, atMillis: Long) = Totp.code(a.params(), atMillis / 1_000)

    @Test
    fun theFirstRequestFromASiteWithOneAccountAsksBeforeSendingAndRemembersTheChoice() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://github.com")

        e.state.check()
        advanceUntilIdle()

        assertEquals(Confirm(e.ui!!.req, GITHUB), e.ui)
        assertEquals(1, e.opened[0])
        assertNull(e.response(), "nada vai ao computador antes do toque")
        assertTrue(e.repo.vault.value.siteChoices.isEmpty())

        e.state.choose(GITHUB)
        runCurrent()

        assertIs<Sent>(e.ui)
        val res = e.response()!!
        assertEquals("code", res.t)
        assertEquals("i1", res.id)
        assertEquals(codeOf(GITHUB, e.clock), res.c)
        assertEquals(saved("https://github.com" to "a1"), e.repo.vault.value.siteChoices)
    }

    @Test
    fun aSiteTheUserAlreadyConfirmedIsSentAutomaticallyAndTheSheetClosesAfter1200ms() = runTest {
        val e = env(choices = mapOf("https://github.com" to "a1"))
        e.request(notebook, key, "i1", "https://github.com")

        e.state.check()
        runCurrent()

        assertIs<Sent>(e.ui)
        assertEquals("code", e.response()!!.t)
        advanceTimeBy(1_199)
        assertIs<Sent>(e.ui)
        assertEquals(0, e.closed[0])
        advanceTimeBy(2)
        assertNull(e.ui)
        assertEquals(1, e.closed[0])
    }

    @Test
    fun aChoiceRememberedOnOneComputerStillAsksOnAnother() = runTest {
        val e = env(choices = mapOf("https://github.com" to "a1"), computers = listOf(notebook, desktop))
        e.request(desktop, key2, "i1", "https://github.com")

        e.state.check()
        runCurrent()

        assertEquals(Confirm(e.ui!!.req, GITHUB), e.ui)
        assertNull(e.response(desktop, key2))
    }

    @Test
    fun severalAccountsAreListedWithTheLastUsedMarkedAndPickingOneSendsItAndRemembersIt() = runTest {
        val e = env(choices = mapOf("https://accounts.google.com" to "g2"))
        e.request(notebook, key, "i1", "https://accounts.google.com")

        e.state.check()
        advanceUntilIdle()

        val pick = assertIs<Pick>(e.ui)
        assertEquals(listOf("g2", "g1"), pick.accounts.map { it.id })
        assertEquals("g2", pick.lastUsedId)
        assertNull(e.response())

        e.state.choose(GOOGLE_1)
        runCurrent()

        assertIs<Sent>(e.ui)
        assertEquals(codeOf(GOOGLE_1, e.clock), e.response()!!.c)
        assertEquals(saved("https://accounts.google.com" to "g1"), e.repo.vault.value.siteChoices)
    }

    @Test
    fun severalAccountsWithoutAPreviousChoiceMarkNoneAsLastUsed() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://accounts.google.com")

        e.state.check()
        advanceUntilIdle()

        val pick = assertIs<Pick>(e.ui)
        assertEquals(listOf("g1", "g2"), pick.accounts.map { it.id })
        assertNull(pick.lastUsedId)
    }

    @Test
    fun aSiteWithoutAnAccountOffersToIgnoreAndIgnoringTellsTheComputerThereIsNoMatch() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://githhub-login.co")

        e.state.check()
        advanceUntilIdle()

        assertIs<NoMatch>(e.ui)
        e.state.dismiss()
        advanceUntilIdle()

        assertNull(e.ui)
        assertEquals(1, e.closed[0])
        assertEquals(ResponseMsg("reject", "i1", r = "nomatch", ts = e.response()!!.ts), e.response())
        assertTrue(e.repo.vault.value.siteChoices.isEmpty())
    }

    @Test
    fun chooseAnAccountAnywayListsEveryAccountAndSendsAndRemembersTheOneTapped() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://githhub-login.co")
        e.state.check()
        advanceUntilIdle()

        e.state.chooseAnyAccount()
        val pick = assertIs<Pick>(e.ui)
        assertEquals(listOf("a1", "g1", "g2", "w1"), pick.accounts.map { it.id })
        assertNull(pick.lastUsedId)

        e.state.choose(AWS)
        runCurrent()

        assertIs<Sent>(e.ui)
        assertEquals(codeOf(AWS, e.clock), e.response()!!.c)
        assertEquals(saved("https://githhub-login.co" to "w1"), e.repo.vault.value.siteChoices)
    }

    @Test
    fun anExpiredRequestShowsItAndRejectsWithExpired() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://github.com", ts = BASE - 70_000)

        e.state.check()
        advanceUntilIdle()

        assertIs<Expired>(e.ui)
        assertEquals("há 1 min", e.state.ago)
        assertEquals("reject", e.response()!!.t)
        assertEquals("expired", e.response()!!.r)

        e.state.dismiss()
        advanceUntilIdle()
        assertNull(e.ui)
        assertEquals("expired", e.response()!!.r, "fechar o aviso não responde de novo")
    }

    @Test
    fun aRequestThatExpiresWhileTheSheetIsOpenIsNotSent() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://github.com", ts = BASE - 2_000)
        e.state.check()
        advanceUntilIdle()
        assertIs<Confirm>(e.ui)

        advanceTimeBy(60_000)
        e.state.choose(GITHUB)
        advanceUntilIdle()

        assertIs<Expired>(e.ui)
        assertEquals("expired", e.response()!!.r)
        assertTrue(e.repo.vault.value.siteChoices.isEmpty())
    }

    @Test
    fun aFailedSendShowsTheErrorAndTryingAgainSends() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://github.com")
        e.state.check()
        advanceUntilIdle()

        e.relay.failWith = RuntimeException("sem rede")
        e.state.choose(GITHUB)
        advanceUntilIdle()

        assertEquals(SendFailed(e.ui!!.req, GITHUB), e.ui)
        assertTrue(e.repo.vault.value.siteChoices.isEmpty())

        e.relay.failWith = null
        e.state.choose(GITHUB)
        runCurrent()

        assertIs<Sent>(e.ui)
        assertEquals("code", e.response()!!.t)
        assertEquals(saved("https://github.com" to "a1"), e.repo.vault.value.siteChoices)
    }

    @Test
    fun cancelingWhileItWaitsForTheNextCodeSendsNoCodeAndRejectsAsIgnored() = runTest {
        // 1 s antes da virada: o handler espera o próximo período antes de enviar.
        val e = env(startAt = 19_000)
        e.request(notebook, key, "i1", "https://github.com", ts = BASE + 19_000 - 2_000)
        e.state.check()
        advanceUntilIdle()
        e.state.choose(GITHUB)
        runCurrent()
        assertIs<Sending>(e.ui)

        e.state.dismiss()
        advanceUntilIdle()

        assertNull(e.ui)
        assertEquals("ignored", e.response()!!.r)
        assertTrue(e.repo.vault.value.siteChoices.isEmpty())
    }

    @Test
    fun onlyTheNewestRequestIsShownAndTheOlderOneIsLeftUntouched() = runTest {
        val e = env(computers = listOf(notebook, desktop))
        e.request(notebook, key, "old", "https://github.com", ts = BASE - 20_000)
        e.request(desktop, key2, "new", "https://github.com", ts = BASE - 3_000)

        e.state.check()
        advanceUntilIdle()

        assertEquals("new", e.ui!!.req.msg.id)
        e.state.dismiss()
        advanceUntilIdle()
        assertEquals("ignored", e.response(desktop, key2)!!.r)
        assertNull(e.response(notebook, key), "o pedido antigo não recebe resposta")
    }

    @Test
    fun noPairedComputerMeansNoRelayCallAndNoSheet() = runTest {
        val e = env(computers = emptyList())

        e.state.check()
        advanceUntilIdle()

        assertNull(e.ui)
        assertEquals(0, e.opened[0])
        assertEquals(0, e.relay.calls)
    }

    @Test
    fun aConfirmedTenantOfASharedHostDoesNotAutoSendToAnotherTenant() = runTest {
        val e = env(choices = mapOf("https://my-app.fly.io" to "w1"), accounts = listOf(GITHUB, GOOGLE_1, GOOGLE_2, AWS, account("fly", "Fly", "sid")))
        e.request(notebook, key, "i1", "https://evil.fly.io")

        e.state.check()
        advanceUntilIdle()

        assertIs<Confirm>(e.ui, "a confirmação de my-app.fly.io não vale para evil.fly.io")
        assertEquals("fly", (e.ui as Confirm).account.id)
        assertNull(e.response(), "nada foi enviado")
    }

    @Test
    fun aConfirmedHttpsOriginDoesNotAutoSendOverPlainHttp() = runTest {
        val e = env(choices = mapOf("https://github.com" to "a1"))
        e.request(notebook, key, "i1", "http://github.com")

        e.state.check()
        advanceUntilIdle()

        assertIs<Confirm>(e.ui)
        assertNull(e.response())
    }

    @Test
    fun aConfirmedGithubDoesNotAutoSendToTheLookalikeGithubXyz() = runTest {
        val e = env(choices = mapOf("https://github.com" to "a1"))
        e.request(notebook, key, "i1", "https://github.xyz")

        e.state.check()
        advanceUntilIdle()

        assertIs<Confirm>(e.ui)
        assertNull(e.response())
    }

    @Test
    fun anOriginConfirmedOverPlainHttpAsksAgainEveryTime() = runTest {
        val e = env(choices = mapOf("http://github.com" to "a1"))
        e.request(notebook, key, "i1", "http://github.com")

        e.state.check()
        advanceUntilIdle()

        assertIs<Confirm>(e.ui)
        assertNull(e.response())
    }

    @Test
    fun closingTheSheetRightAfterTheExpiredNoticeStillRejectsAsExpired() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://github.com", ts = BASE - 2_000)
        e.state.check()
        advanceUntilIdle()
        advanceTimeBy(60_000)

        e.state.choose(GITHUB)
        runCurrent()
        e.state.dismiss()
        advanceUntilIdle()

        assertNull(e.ui)
        assertEquals("expired", e.response()!!.r)
    }

    @Test
    fun whenTheListIsNotOnTopTheRequestIsDroppedAndResetClearsASheetThatIsOpen() = runTest {
        val e = env(canOpen = false)
        e.request(notebook, key, "i1", "https://github.com")
        e.state.check()
        advanceUntilIdle()
        assertNull(e.ui)

        val open = env()
        open.request(notebook, key, "i1", "https://github.com")
        open.state.check()
        advanceUntilIdle()
        assertIs<Confirm>(open.ui)
        open.state.reset()
        assertNull(open.ui)
        assertEquals(0, open.closed[0])
        assertNull(open.response())
    }

    private suspend fun TestScope.unlockedApp(): AppState {
        val platform = FakePlatform()
        val seed = VaultRepository(platform.secureStore) { BASE / 1_000 }
        seed.load()
        seed.restore(Vault(accounts = listOf(GITHUB)))
        seed.addComputer(notebook)
        val json = Messages.json.encodeToString(RequestMsg.serializer(), RequestMsg("req", "i1", "https://github.com", BASE - 2_000))
        platform.relay.slots[notebook.channel to Slot.REQ] = PairingCrypto.seal(key, notebook.channel, Slot.REQ, json)
        val app = AppState(platform, { (BASE + testScheduler.currentTime) / 1_000 }, backgroundScope)
        app.lock.unlock()
        runCurrent()
        advanceUntilIdle()
        return app
    }

    @Test
    fun unlockingOpensTheSheetOverTheListAndClosingItGoesBackToTheList() = runTest {
        val app = unlockedApp()
        assertEquals(listOf(Route.Codes, Route.Request), app.stack.value)
        assertIs<Confirm>(app.request.ui.value)

        app.request.dismiss()
        advanceUntilIdle()

        assertEquals(listOf(Route.Codes), app.stack.value)
        assertNull(app.request.ui.value)
    }

    @Test
    fun lockingTheAppDropsTheOpenSheetWithoutAnswering() = runTest {
        val app = unlockedApp()
        assertIs<Confirm>(app.request.ui.value)

        app.lockNow()

        assertEquals(listOf(Route.Lock), app.stack.value)
        assertNull(app.request.ui.value)
    }

    private fun Env.sitesOf(id: String) = repo.vault.value.accounts.first { it.id == id }.sites

    @Test
    fun aSentCodeLinksTheOriginToTheAccount() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://github.com")
        e.state.check()
        advanceUntilIdle()

        e.state.choose(GITHUB)
        runCurrent()

        assertIs<Sent>(e.ui)
        assertEquals(listOf("https://github.com"), e.sitesOf("a1"))
    }

    @Test
    fun pickingFromAnyAccountAlsoLinksTheSite() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://portal.exemplo.com.br")
        e.state.check()
        advanceUntilIdle()
        assertIs<NoMatch>(e.ui)

        e.state.chooseAnyAccount()
        e.state.choose(AWS)
        runCurrent()

        assertIs<Sent>(e.ui)
        assertEquals(listOf("https://portal.exemplo.com.br"), e.sitesOf("w1"))
    }

    @Test
    fun aLinkedAccountOpensConfirmOnAnotherComputer() = runTest {
        val linked = GITHUB.copy(issuer = "Minha Empresa", sites = listOf("https://github.com"))
        val e = env(accounts = listOf(linked, AWS), choices = mapOf("https://github.com" to "a1"), computers = listOf(notebook, desktop))
        e.request(desktop, key2, "i1", "https://github.com")

        e.state.check()
        runCurrent()

        assertEquals(Confirm(e.ui!!.req, linked), e.ui)
        assertNull(e.response(desktop, key2))
    }

    @Test
    fun aFailedSendDoesNotLinkTheSite() = runTest {
        val e = env()
        e.request(notebook, key, "i1", "https://github.com")
        e.state.check()
        advanceUntilIdle()

        e.relay.failWith = RuntimeException("sem rede")
        e.state.choose(GITHUB)
        runCurrent()

        assertIs<SendFailed>(e.ui)
        assertEquals(emptyList(), e.sitesOf("a1"))
    }

    @Test
    fun aRememberedChoiceStillLinksTheSite() = runTest {
        val e = env(choices = mapOf("https://github.com" to "a1"))
        e.request(notebook, key, "i1", "https://github.com")
        e.state.check()
        runCurrent()

        assertIs<Sent>(e.ui)
        assertEquals(listOf("https://github.com"), e.sitesOf("a1"))
    }

    @Test
    fun aComputerThatRemovedThePairingIsReportedOnceAndNothingIsSentBack() = runTest {
        val route = CryptographyRandom.nextBytes(32)
        val laptop = notebook.copy(routeKeyB64 = b64u.encode(route))
        val e = env(computers = listOf(laptop))
        val ch = PairingCrypto.requestChannel(route, 0)
        e.relay.slots[ch to Slot.REQ] = PairingCrypto.seal(key, ch, Slot.REQ, """{"t":"revoked","ts":$BASE}""", v = 2)

        e.state.check()
        advanceUntilIdle()

        val ui = assertIs<Revoked>(e.ui)
        assertEquals("Notebook · Chrome", ui.req.computer.name)
        assertTrue(e.repo.vault.value.computers.isEmpty())
        e.state.dismiss()
        advanceUntilIdle()
        assertNull(e.ui)
        assertTrue(e.relay.slots.isEmpty(), "no answer goes to a computer that is gone")
    }
}
