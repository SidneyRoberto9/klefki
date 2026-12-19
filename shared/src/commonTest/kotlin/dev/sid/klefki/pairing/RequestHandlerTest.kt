package dev.sid.klefki.pairing

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.params
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.Totp
import dev.sid.klefki.vault.VaultRepository
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeRelay : RelayClient {
    val slots = mutableMapOf<Pair<String, Slot>, String>()
    val deleted = mutableListOf<Pair<String, Slot>>()
    val brokenRelays = mutableSetOf<String>()
    var failDeletes = false

    private fun check(relay: String) {
        if (relay in brokenRelays) throw RelayException(503)
    }

    override suspend fun put(relay: String, channel: String, slot: Slot, blob: String) {
        check(relay)
        slots[channel to slot] = blob
    }

    override suspend fun get(relay: String, channel: String, slot: Slot, waitSeconds: Int): String? {
        check(relay)
        return slots[channel to slot]
    }

    override suspend fun delete(relay: String, channel: String, slot: Slot) {
        check(relay)
        if (failDeletes) throw RelayException(500)
        slots.remove(channel to slot)
        deleted += channel to slot
    }
}

class RequestHandlerTest {
    private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private val key = CryptographyRandom.nextBytes(32)
    private val key2 = CryptographyRandom.nextBytes(32)

    // 2 s antes da virada do período de 30 s (1_700_000_010 é múltiplo de 30).
    private val baseMillis = 1_700_000_008_000L

    private val computer = Computer("c1AAAAAAAAAAAAAAAAAAAA", "Chrome · Linux", "http://relay", b64u.encode(key), 1L)
    private val computer2 = Computer("c2AAAAAAAAAAAAAAAAAAAA", "Firefox", "http://relay2", b64u.encode(key2), 1L)

    private val github = Account("a1", "GitHub", "sid", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 0)
    private val google = Account("a2", "Google", "a", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 0)

    private class Env(val relay: FakeRelay, val repo: VaultRepository, val handler: RequestHandler)

    private suspend fun TestScope.env(
        base: Long = baseMillis,
        computers: List<Computer> = listOf(computer),
    ): Env {
        val relay = FakeRelay()
        val repo = VaultRepository(FakeSecureStore()) { 1_000L }
        repo.load()
        repo.restore(Vault(accounts = listOf(github, google)))
        computers.forEach { repo.addComputer(it) }
        return Env(relay, repo, RequestHandler(repo, relay, { base + testScheduler.currentTime }))
    }

    private suspend fun putReq(env: Env, c: Computer, k: ByteArray, id: String, origin: String, ts: Long) {
        val json = Messages.json.encodeToString(RequestMsg.serializer(), RequestMsg("req", id, origin, ts))
        env.relay.slots[c.channel to Slot.REQ] = PairingCrypto.seal(k, c.channel, Slot.REQ, json)
    }

    private suspend fun readRes(env: Env, c: Computer, k: ByteArray): ResponseMsg {
        val blob = checkNotNull(env.relay.slots[c.channel to Slot.RES]) { "no res" }
        return Messages.json.decodeFromString(ResponseMsg.serializer(), PairingCrypto.open(k, c.channel, Slot.RES, blob))
    }

    @Test
    fun pendingFlagsExpiredRequestsOnBothSidesOfTheWindow() = runTest {
        val e = env()
        fun lastRequestAt() = e.repo.vault.value.computers.single().lastRequestAt
        putReq(e, computer, key, "i1", "https://github.com", baseMillis - 61_000)
        assertTrue(e.handler.pending().single().expired)
        assertNull(lastRequestAt())
        putReq(e, computer, key, "i2", "https://github.com", baseMillis + 31_000)
        assertTrue(e.handler.pending().single().expired)
        assertNull(lastRequestAt())
        putReq(e, computer, key, "i3", "https://github.com", baseMillis - 59_000)
        assertFalse(e.handler.pending().single().expired)
        assertEquals(baseMillis, lastRequestAt())
        putReq(e, computer, key, "i4", "https://github.com", baseMillis + 29_000)
        assertFalse(e.handler.pending().single().expired)
    }

    @Test
    fun pendingFillsSiteCandidatesAndLastRequest() = runTest {
        val e = env()
        putReq(e, computer, key, "i1", "https://accounts.google.com", baseMillis - 1_000)
        val p = e.handler.pending().single()
        assertEquals("i1", p.msg.id)
        assertEquals("google.com", p.site)
        assertEquals(computer.channel, p.computer.channel)
        assertEquals(listOf("a2"), p.candidates.map { it.id })
        assertEquals(baseMillis, e.repo.vault.value.computers.single().lastRequestAt)
    }

    @Test
    fun anAccountInTheTrashIsNeverACandidateEvenIfItWasTheSiteChoice() = runTest {
        val e = env()
        e.repo.setSiteChoice("${computer.channel} https://accounts.google.com", "a2")
        e.repo.trash("a2")
        putReq(e, computer, key, "i1", "https://accounts.google.com", baseMillis - 1_000)
        assertEquals(emptyList(), e.handler.pending().single().candidates.map { it.id })
    }

    @Test
    fun pendingDropsGarbageAndSurvivesABrokenRelay() = runTest {
        val e = env(computers = listOf(computer, computer2))
        e.relay.slots[computer.channel to Slot.REQ] = "not-a-sealed-blob"
        putReq(e, computer2, key2, "i9", "https://github.com", baseMillis)
        val list = e.handler.pending()
        assertEquals(listOf("i9"), list.map { it.msg.id })
        assertNull(e.relay.slots[computer.channel to Slot.REQ])

        e.relay.brokenRelays += "http://relay"
        e.relay.slots[computer.channel to Slot.REQ] = "x"
        assertEquals(listOf("i9"), e.handler.pending().map { it.msg.id })
    }

    @Test
    fun pendingGivesUpAfterFiveSecondsAndKeepsWhatItHas() = runTest {
        val e = env(computers = listOf(computer, computer2))
        putReq(e, computer, key, "fast", "https://github.com", baseMillis)
        putReq(e, computer2, key2, "slow", "https://github.com", baseMillis)
        val slowRelay = object : RelayClient by e.relay {
            override suspend fun get(relay: String, channel: String, slot: Slot, waitSeconds: Int): String? {
                if (relay == "http://relay2") delay(60_000)
                return e.relay.get(relay, channel, slot, waitSeconds)
            }
        }
        val handler = RequestHandler(e.repo, slowRelay, { baseMillis + testScheduler.currentTime })
        assertEquals(listOf("fast"), handler.pending().map { it.msg.id })
        assertEquals(5_000, testScheduler.currentTime)
    }

    @Test
    fun sendWaitsForTheNextPeriodWhenTheCodeIsAboutToExpire() = runTest {
        val e = env()
        putReq(e, computer, key, "i1", "https://github.com", baseMillis)
        val p = e.handler.pending().single()
        val params = github.params()
        val stale = Totp.code(params, 1_700_000_008)
        val fresh = Totp.code(params, 1_700_000_010)
        assertTrue(stale != fresh)

        assertEquals(SendResult.Sent, e.handler.send(p, github))

        assertTrue(testScheduler.currentTime >= 2_000)
        val res = readRes(e, computer, key)
        assertEquals("code", res.t)
        assertEquals("i1", res.id)
        assertEquals(fresh, res.c)
        assertEquals(baseMillis + testScheduler.currentTime, res.ts)
        assertNull(e.relay.slots[computer.channel to Slot.REQ])
    }

    // A virada do período de 30 s cai em 1_700_000_010_000; send() espera quando faltam 3000 ms ou menos.
    private suspend fun TestScope.waitedWith(msLeft: Long): Long {
        val e = env(base = 1_700_000_010_000L - msLeft)
        putReq(e, computer, key, "i1", "https://github.com", 1_700_000_010_000L - msLeft)
        val p = e.handler.pending().single()
        assertEquals(SendResult.Sent, e.handler.send(p, github))
        return testScheduler.currentTime
    }

    @Test
    fun sendBoundaryAt2999MsWaitsForTheNextPeriod() = runTest { assertEquals(2_999L + 50, waitedWith(2_999)) }

    @Test
    fun sendBoundaryAt3000MsWaitsForTheNextPeriod() = runTest { assertEquals(3_000L + 50, waitedWith(3_000)) }

    @Test
    fun sendBoundaryAt3001MsDoesNotWait() = runTest {
        assertEquals(0L, waitedWith(3_001))
    }

    @Test
    fun sendReportsRelayFailureWhenTheResponseCannotBePut() = runTest {
        val e = env()
        putReq(e, computer, key, "i1", "https://github.com", baseMillis)
        val p = e.handler.pending().single()
        e.relay.brokenRelays += computer.relay
        assertEquals(SendResult.Failed("relay"), e.handler.send(p, github))
    }

    @Test
    fun sendDoesNotWaitWhenThereIsTimeLeft() = runTest {
        val e = env(base = 1_700_000_000_000L)
        putReq(e, computer, key, "i1", "https://github.com", 1_700_000_000_000L)
        val p = e.handler.pending().single()
        assertEquals(SendResult.Sent, e.handler.send(p, github))
        assertEquals(0, testScheduler.currentTime)
        assertEquals(Totp.code(github.params(), 1_700_000_000), readRes(e, computer, key).c)
    }

    @Test
    fun rejectSendsReasonAndConsumesTheRequest() = runTest {
        val e = env()
        putReq(e, computer, key, "i1", "https://example.org", baseMillis)
        val p = e.handler.pending().single()
        e.handler.reject(p, "nomatch")
        val res = readRes(e, computer, key)
        assertEquals(ResponseMsg("reject", "i1", null, "nomatch", baseMillis), res)
        assertNull(e.relay.slots[computer.channel to Slot.REQ])
    }

    @Test
    fun aFailedDeleteAfterTheResponseLandedDoesNotFailSendOrReject() = runTest {
        val e = env()
        putReq(e, computer, key, "i1", "https://github.com", baseMillis)
        val p = e.handler.pending().single()
        e.relay.failDeletes = true
        assertEquals(SendResult.Sent, e.handler.send(p, github))
        assertEquals("code", readRes(e, computer, key).t)
        e.handler.reject(p, "ignored")
        assertEquals("reject", readRes(e, computer, key).t)
    }

    @Test
    fun rememberChoiceIsStoredInTheVault() = runTest {
        val e = env()
        e.handler.rememberChoice(computer.channel, "https://accounts.google.com", "a2")
        assertEquals(mapOf("${computer.channel} https://accounts.google.com" to "a2"), e.repo.vault.value.siteChoices)
    }

    @Test
    fun pairStoresTheComputerOnceTheExtensionConsumesTheSlot() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome · Linux")
        launch {
            delay(2_500)
            e.relay.slots.remove(info.channel to Slot.PAIR)
        }
        val result = e.handler.pair(info, "Pixel")
        val paired = assertIs<PairResult.Paired>(result)
        assertEquals(info.channel, paired.computer.channel)
        assertEquals("Chrome · Linux", paired.computer.name)
        assertEquals(baseMillis + testScheduler.currentTime, paired.computer.pairedAt)
        assertEquals(paired.computer, e.repo.vault.value.computers.single())
        assertEquals(3_000, testScheduler.currentTime)
    }

    @Test
    fun pairExpiresAndDeletesTheSlotWhenNobodyReadsIt() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome")
        assertEquals(PairResult.Expired, e.handler.pair(info, "Pixel"))
        assertEquals(10_000, testScheduler.currentTime)
        assertNull(e.relay.slots[info.channel to Slot.PAIR])
        assertTrue(e.repo.vault.value.computers.isEmpty())
    }
}
