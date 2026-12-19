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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeRelay : RelayClient {
    val slots = mutableMapOf<Pair<String, Slot>, String>()
    val deleted = mutableListOf<Pair<String, Slot>>()
    val brokenRelays = mutableSetOf<String>()
    var failDeletes = false
    var getDelay = 0L

    private fun check(relay: String) {
        if (relay in brokenRelays) throw RelayException(503)
    }

    override suspend fun put(relay: String, channel: String, slot: Slot, blob: String) {
        check(relay)
        slots[channel to slot] = blob
    }

    override suspend fun get(relay: String, channel: String, slot: Slot, waitSeconds: Int): String? {
        if (getDelay > 0) delay(getDelay)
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
    fun sendRefusesAnAccountThatWentToTheTrashAfterTheRequestWasFetched() = runTest {
        val e = env(base = 1_700_000_000_000L)
        putReq(e, computer, key, "i1", "https://github.com", 1_700_000_000_000L)
        val p = e.handler.pending().single()
        e.repo.trash(github.id)

        assertEquals(SendResult.Failed("gone"), e.handler.send(p, github))
        assertNull(e.relay.slots[computer.channel to Slot.RES])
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

    // ---------- v2 ----------

    private val route = CryptographyRandom.nextBytes(32)
    private val v2 = Computer("c3AAAAAAAAAAAAAAAAAAAA", "Chrome · Mac", "http://relay", b64u.encode(key), 1L, routeKeyB64 = b64u.encode(route))

    private suspend fun ch(i: Long) = PairingCrypto.requestChannel(route, i)

    private suspend fun putV2(env: Env, i: Long, json: String) {
        env.relay.slots[ch(i) to Slot.REQ] = PairingCrypto.seal(key, ch(i), Slot.REQ, json, v = 2)
    }

    private fun reqJson(id: String, ts: Long) = Messages.json.encodeToString(RequestMsg.serializer(), RequestMsg("req", id, "https://github.com", ts))

    private suspend fun readResV2(env: Env, i: Long): ResponseMsg {
        val blob = checkNotNull(env.relay.slots[ch(i) to Slot.RES]) { "no res at $i" }
        return Messages.json.decodeFromString(ResponseMsg.serializer(), PairingCrypto.open(key, ch(i), Slot.RES, blob, v = 2))
    }

    private fun stored(e: Env) = e.repo.vault.value.computers.singleOrNull { it.channel == v2.channel }

    // Faz o papel da extensão v2: lê o slot pair, confere o SAS, espera o ack do celular e devolve o dela.
    private suspend fun TestScope.extensionV2(
        e: Env,
        info: PairInfo,
        ext: EcKeyPair,
        sas: CompletableDeferred<String>,
        ack: Boolean = true,
        clickAfter: Long = 0,
        reply: String = """{"t":"ack"}""",
    ) = launch {
        var blob: String? = null
        while (blob == null) {
            delay(100)
            blob = e.relay.slots[info.channel to Slot.PAIR]
        }
        e.relay.slots.remove(info.channel to Slot.PAIR)
        val pair = Messages.json.decodeFromString(PairMsg.serializer(), b64u.decode(blob).decodeToString())
        assertEquals(2, pair.v)
        val s = PairingCrypto.v2Secrets(ext, pair.k, info.channel, ext.publicB64, pair.k)
        assertEquals("""{"t":"pair","n":"Pixel"}""", PairingCrypto.open(s.key, info.channel, Slot.PAIR, pair.m, v = 2))
        sas.complete(s.sas)
        var phoneAck: String? = null
        while (phoneAck == null) {
            delay(100)
            phoneAck = e.relay.slots.remove(info.channel to Slot.RES)
        }
        assertEquals("""{"t":"ack"}""", PairingCrypto.open(s.key, info.channel, Slot.RES, phoneAck, v = 2))
        delay(clickAfter) // the person still has to click "Os códigos são iguais" in the popup
        if (ack) e.relay.slots[info.channel to Slot.REQ] = PairingCrypto.seal(s.key, info.channel, Slot.REQ, reply, v = 2)
    }

    // The sealed message the phone left in `res` for the extension, opened with the key the extension derives.
    private suspend fun resForExtension(e: Env, info: PairInfo, ext: EcKeyPair, phonePub: String): String? {
        val blob = e.relay.slots[info.channel to Slot.RES] ?: return null
        val s = PairingCrypto.v2Secrets(ext, phonePub, info.channel, ext.publicB64, phonePub)
        return PairingCrypto.open(s.key, info.channel, Slot.RES, blob, v = 2)
    }

    private fun phonePub(e: Env, info: PairInfo) =
        Messages.json.decodeFromString(PairMsg.serializer(), b64u.decode(e.relay.slots[info.channel to Slot.PAIR]!!).decodeToString()).k

    @Test
    fun v2PairingShowsTheSameSasAndStoresOnlyAfterTheExtensionAcks() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome · Linux", max = 2)
        val extSas = CompletableDeferred<String>()
        extensionV2(e, info, ext, extSas)
        var shown: String? = null
        val result = e.handler.pair(info, "Pixel") { sas ->
            shown = sas
            assertEquals(extSas.await(), sas)
            assertTrue(e.repo.vault.value.computers.isEmpty(), "nothing is stored before the confirmation")
            true
        }
        val paired = assertIs<PairResult.Paired>(result)
        assertTrue(shown!!.matches(Regex("[0-9]{6}")))
        assertEquals(paired.computer, e.repo.vault.value.computers.single())
        assertTrue(paired.computer.routeKeyB64 != null)
        assertNull(e.relay.slots[info.channel to Slot.REQ], "the extension's ack is consumed")
    }

    @Test
    fun v2PairingWaitsUpToAMinuteForTheClickOnTheComputer() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome", max = 2)
        extensionV2(e, info, ext, CompletableDeferred(), clickAfter = 50_000)
        assertIs<PairResult.Paired>(e.handler.pair(info, "Pixel") { true })
    }

    @Test
    fun v2PairingThatTheUserCancelsStoresNothingAndTellsTheExtension() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome", max = 2)
        var pub = ""
        assertEquals(PairResult.Cancelled, e.handler.pair(info, "Pixel") { pub = phonePub(e, info); false })
        assertTrue(e.repo.vault.value.computers.isEmpty())
        assertNull(e.relay.slots[info.channel to Slot.PAIR])
        assertEquals("""{"t":"cancel"}""", resForExtension(e, info, ext, pub), "a cancel, never an ack")
    }

    @Test
    fun v2PairingEndsWhenTheExtensionCancelsWhileTheCodeIsOnScreen() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome", max = 2)
        launch {
            delay(3_000)
            val k = phonePub(e, info)
            val s = PairingCrypto.v2Secrets(ext, k, info.channel, ext.publicB64, k)
            e.relay.slots[info.channel to Slot.REQ] = PairingCrypto.seal(s.key, info.channel, Slot.REQ, """{"t":"cancel"}""", v = 2)
        }
        val result = e.handler.pair(info, "Pixel") { CompletableDeferred<Boolean>().await() } // nobody answers on the phone
        assertEquals(PairResult.Cancelled, result)
        assertTrue(testScheduler.currentTime < 10_000)
        assertTrue(e.repo.vault.value.computers.isEmpty())
        assertNull(e.relay.slots[info.channel to Slot.RES], "no ack goes out")
    }

    @Test
    fun v2PairingEndsWhenTheExtensionCancelsInsteadOfAcking() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome", max = 2)
        extensionV2(e, info, ext, CompletableDeferred(), clickAfter = 2_000, reply = """{"t":"cancel"}""")
        assertEquals(PairResult.Cancelled, e.handler.pair(info, "Pixel") { true })
        assertTrue(testScheduler.currentTime < 10_000)
        assertTrue(e.repo.vault.value.computers.isEmpty())
    }

    @Test
    fun retryingTheSameQrAfterANetworkErrorShowsTheSameCode() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome", max = 2)
        var first = ""
        assertFailsWith<RelayException> {
            e.handler.pair(info, "Pixel") { sas ->
                first = sas
                e.relay.brokenRelays += "http://relay" // the ack cannot go out
                true
            }
        }
        e.relay.brokenRelays.clear()
        var second = ""
        e.handler.pair(info, "Pixel") { sas -> second = sas; false }
        assertEquals(first, second, "the extension still shows the code from the first scan")
    }

    @Test
    fun v2PairingRidesOutABriefRelayOutageWhileWaitingForTheExtensionsAck() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome", max = 2)
        extensionV2(e, info, ext, CompletableDeferred(), clickAfter = 1_000)
        launch {
            while (e.relay.slots[info.channel to Slot.RES] == null) delay(10)
            e.relay.brokenRelays += "http://relay"
            delay(3_000)
            e.relay.brokenRelays.clear()
        }
        assertIs<PairResult.Paired>(e.handler.pair(info, "Pixel") { true })
    }

    @Test
    fun v2PairingStoresNothingUntilTheExtensionsAckIsTakenFromTheRelay() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome", max = 2)
        extensionV2(e, info, ext, CompletableDeferred())
        e.relay.failDeletes = true // the extension stores only once its ack is gone: the phone must not store before that
        assertEquals(PairResult.Expired, e.handler.pair(info, "Pixel") { true })
        assertTrue(e.repo.vault.value.computers.isEmpty())
    }

    @Test
    fun theAckWindowFollowsTheClockNotJustTheSleeps() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome", max = 2)
        e.relay.getDelay = 5_000 // a slow relay: each look costs 5 s on top of the 1 s pause
        assertEquals(PairResult.Expired, e.handler.pair(info, "Pixel") { true })
        assertTrue(testScheduler.currentTime < 80_000, "took ${testScheduler.currentTime} ms")
    }

    @Test
    fun v2PairingWithoutTheExtensionsAckExpiresAndStoresNothing() = runTest {
        val e = env(computers = emptyList())
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", ext.publicB64, "Chrome", max = 2)
        val job = extensionV2(e, info, ext, CompletableDeferred(), ack = false)
        var pub = ""
        assertEquals(PairResult.Expired, e.handler.pair(info, "Pixel") { pub = phonePub(e, info); true })
        job.join()
        assertTrue(e.repo.vault.value.computers.isEmpty())
        assertEquals("""{"t":"cancel"}""", resForExtension(e, info, ext, pub), "the extension is told to stop waiting")
    }

    @Test
    fun aV1QrIsAnsweredWithV1AndNeverAsksForTheSas() = runTest {
        val e = env(computers = emptyList())
        val info = PairInfo("http://relay", "pAAAAAAAAAAAAAAAAAAAAA", PairingCrypto.generateKeyPair().publicB64, "Chrome")
        launch {
            delay(1_500)
            val pair = Messages.json.decodeFromString(PairMsg.serializer(), b64u.decode(e.relay.slots.remove(info.channel to Slot.PAIR)!!).decodeToString())
            assertEquals(1, pair.v)
        }
        val paired = assertIs<PairResult.Paired>(e.handler.pair(info, "Pixel") { error("no SAS in v1") })
        assertNull(paired.computer.routeKeyB64)
    }

    @Test
    fun v2RequestsAreFoundOnTheirOwnChannelsAroundTheNextIndex() = runTest {
        val e = env(computers = listOf(v2.copy(next = 5)))
        putV2(e, 6, reqJson("r6", baseMillis))
        putV2(e, 7, reqJson("r7", baseMillis)) // outside the window: next - 1 .. next + 1
        e.relay.slots[v2.channel to Slot.REQ] = "garbage" // the pairing channel is not used after pairing
        val found = e.handler.pending().single()
        assertEquals("r6", found.msg.id)
        assertEquals(ch(6), found.channel)
        e.handler.reject(found, "ignored")
        assertEquals("reject", readResV2(e, 6).t)
        assertNull(e.relay.slots[ch(6) to Slot.REQ])
        assertEquals(7, stored(e)!!.next)
        assertEquals("r7", e.handler.pending().single().msg.id, "the window moved")
    }

    @Test
    fun aV2CodeIsSentSealedOnTheRequestChannel() = runTest {
        val e = env(computers = listOf(v2))
        putV2(e, 0, reqJson("r0", baseMillis))
        val p = e.handler.pending().single()
        assertEquals(SendResult.Sent, e.handler.send(p, github))
        assertEquals("code", readResV2(e, 0).t)
        assertEquals(1, stored(e)!!.next)
    }

    @Test
    fun aRevocationFromTheExtensionRemovesTheComputerAndIsReported() = runTest {
        val e = env(computers = listOf(v2.copy(next = 3)))
        e.repo.setSiteChoice(DomainMatch.choiceKey(v2.channel, "https://github.com"), "a1")
        putV2(e, 3, """{"t":"revoked","ts":$baseMillis}""")
        val found = e.handler.pending().single()
        assertTrue(found.revoked)
        assertEquals("Chrome · Mac", found.computer.name)
        assertNull(stored(e))
        assertTrue(e.repo.vault.value.siteChoices.isEmpty())
        assertNull(e.relay.slots[ch(3) to Slot.REQ])
    }

    @Test
    fun aRemovedV2ComputerAnswersItsNextRequestWithRevokedAndIsThenForgotten() = runTest {
        val e = env(computers = listOf(v2.copy(next = 2)))
        e.handler.revoke(v2.channel)
        assertEquals(baseMillis, stored(e)!!.revokedAt)
        putV2(e, 2, reqJson("r2", baseMillis))
        assertTrue(e.handler.pending().isEmpty(), "nothing to show on the phone")
        val res = readResV2(e, 2)
        assertEquals("revoked", res.t)
        assertEquals("r2", res.id)
        assertNull(stored(e))
    }

    @Test
    fun aRemovedV2ComputerThatNeverAsksAgainIsForgottenAfter30Days() = runTest {
        val e = env(computers = listOf(v2.copy(revokedAt = baseMillis - 31L * 86_400_000)))
        assertTrue(e.handler.pending().isEmpty())
        assertNull(stored(e))
    }

    @Test
    fun removingAV1ComputerForgetsItAtOnce() = runTest {
        val e = env()
        e.handler.revoke(computer.channel)
        assertTrue(e.repo.vault.value.computers.isEmpty())
    }
}
