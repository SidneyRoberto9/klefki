package dev.sid.klefki.pairing

import dev.sid.klefki.model.Vault
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.vault.VaultRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.ServerSocket
import java.net.URI
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

// Repasse de verdade (relay/server.mjs) em uma porta livre; a "extensão" é simulada com PairingCrypto.
class RelayIntegrationTest {
    private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private val channel = b64u.encode(ByteArray(16) { 7 })
    private lateinit var process: Process
    private lateinit var relayUrl: String
    private val http = HttpClient(OkHttp)
    private val relay = KtorRelayClient(http)

    @BeforeTest
    fun startRelay() {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "relay/server.mjs").exists()) dir = dir.parentFile
        val server = File(checkNotNull(dir) { "relay/server.mjs não encontrado" }, "relay/server.mjs")
        val port = ServerSocket(0).use { it.localPort }
        process = ProcessBuilder("node", server.path)
            .apply { environment()["PORT"] = port.toString() }
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.to(File("/dev/null")))
            .start()
        relayUrl = "http://127.0.0.1:$port"
        val deadline = System.currentTimeMillis() + 10_000
        while (true) {
            val up = runCatching { URI("$relayUrl/healthz").toURL().readText() == "ok" }.getOrDefault(false)
            if (up) break
            check(System.currentTimeMillis() < deadline && process.isAlive) { "o repasse não subiu" }
            Thread.sleep(50)
        }
    }

    @AfterTest
    fun stopRelay() {
        http.close()
        process.destroy()
        process.waitFor()
    }

    private suspend fun handler(): RequestHandler {
        val repo = VaultRepository(FakeSecureStore()) { 1L }
        repo.load()
        return RequestHandler(repo, relay, System::currentTimeMillis, pairWindow = 1_500.milliseconds, pairPoll = 100.milliseconds)
    }

    @Test
    fun clientRoundTripsBlobsAndLongPollTimesOutWith204() = runBlocking<Unit> {
        assertNull(relay.get(relayUrl, channel, Slot.REQ, 0))
        relay.put(relayUrl, channel, Slot.REQ, "abc_-")
        assertEquals("abc_-", relay.get(relayUrl, channel, Slot.REQ, 0))
        relay.delete(relayUrl, channel, Slot.REQ)
        assertNull(relay.get(relayUrl, channel, Slot.REQ, 1))
        assertFailsWith<RelayException> { relay.get(relayUrl, "short", Slot.REQ, 0) }
    }

    @Test
    fun pairingCompletesWhenTheExtensionConsumesTheSlot() = runBlocking<Unit> {
        val handler = handler()
        val ext = PairingCrypto.generateKeyPair()
        val info = PairInfo(relayUrl, channel, ext.publicB64, "Chrome · Linux")

        val extensionKey = async {
            withTimeout(5_000) {
                var blob: String? = null
                while (blob == null) blob = relay.get(relayUrl, channel, Slot.PAIR, 1)
                val msg = Messages.json.decodeFromString(PairMsg.serializer(), b64u.decode(blob).decodeToString())
                val key = PairingCrypto.deriveSessionKey(ext, msg.k, channel)
                assertEquals("""{"t":"pair","n":"Pixel"}""", PairingCrypto.open(key, channel, Slot.PAIR, msg.m))
                assertTrue("Pixel" !in b64u.decode(blob).decodeToString())
                relay.delete(relayUrl, channel, Slot.PAIR)
                key
            }
        }
        val result = handler.pair(info, "Pixel")

        val paired = assertIs<PairResult.Paired>(result)
        assertContentEquals(extensionKey.await(), b64u.decode(paired.computer.sessionKeyB64))
        assertEquals(relayUrl, paired.computer.relay)
        assertNull(relay.get(relayUrl, channel, Slot.PAIR, 0))
    }

    @Test
    fun pairingExpiresWhenNobodyReadsTheSlot() = runBlocking<Unit> {
        val ext = PairingCrypto.generateKeyPair()
        val result = handler().pair(PairInfo(relayUrl, channel, ext.publicB64, "Chrome"), "Pixel")
        assertEquals(PairResult.Expired, result)
        assertNull(relay.get(relayUrl, channel, Slot.PAIR, 0))
    }

    @Test
    fun requestAndResponseFlowThroughTheRealRelay() = runBlocking<Unit> {
        val repo = VaultRepository(FakeSecureStore()) { 1L }
        repo.load()
        val key = PairingCrypto.deriveSessionKey(PairingCrypto.generateKeyPair(), PairingCrypto.generateKeyPair().publicB64, channel)
        val account = dev.sid.klefki.model.Account("a1", "GitHub", "sid", null, "JBSWY3DPEHPK3PXP", dev.sid.klefki.totp.HashAlgorithm.SHA1, 6, 30, null, 0)
        repo.restore(Vault(accounts = listOf(account)))
        repo.addComputer(dev.sid.klefki.model.Computer(channel, "Chrome", relayUrl, b64u.encode(key), 1L))
        val handler = RequestHandler(repo, relay, System::currentTimeMillis)

        val req = Messages.json.encodeToString(RequestMsg.serializer(), RequestMsg("req", "id1", "https://github.com", System.currentTimeMillis()))
        relay.put(relayUrl, channel, Slot.REQ, PairingCrypto.seal(key, channel, Slot.REQ, req))

        val pending = handler.pending().single()
        assertEquals(listOf("a1"), pending.candidates.map { it.id })
        handler.reject(pending, "ignored")

        val res = PairingCrypto.open(key, channel, Slot.RES, checkNotNull(relay.get(relayUrl, channel, Slot.RES, 0)))
        assertEquals("ignored", Messages.json.decodeFromString(ResponseMsg.serializer(), res).r)
        assertNull(relay.get(relayUrl, channel, Slot.REQ, 0))
        assertTrue(handler.pending().isEmpty())
    }

    private fun deadRelayUrl() = "http://127.0.0.1:${ServerSocket(0).use { it.localPort }}"

    private fun <T> withStatusServer(status: Int, block: (String) -> T): T {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            ex.sendResponseHeaders(status, -1)
            ex.close()
        }
        server.start()
        try {
            return block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun relayDownSurfacesNetworkErrorsNotRelayException() = runBlocking<Unit> {
        val dead = deadRelayUrl()
        assertFailsWith<java.io.IOException> { relay.get(dead, channel, Slot.REQ, 0) }
        assertFailsWith<java.io.IOException> { relay.put(dead, channel, Slot.REQ, "x") }
        assertFailsWith<java.io.IOException> { relay.delete(dead, channel, Slot.REQ) }
    }

    @Test
    fun serverErrorsBecomeRelayExceptionWithTheStatus() = runBlocking<Unit> {
        for (status in listOf(500, 502, 503)) {
            withStatusServer(status) { url ->
                runBlocking {
                    assertEquals(status, assertFailsWith<RelayException> { relay.get(url, channel, Slot.REQ, 0) }.status)
                    assertEquals(status, assertFailsWith<RelayException> { relay.put(url, channel, Slot.REQ, "x") }.status)
                    assertEquals(status, assertFailsWith<RelayException> { relay.delete(url, channel, Slot.REQ) }.status)
                }
            }
        }
    }

    @Test
    fun pendingAndSendDegradeGracefullyWhenTheRelayIsDown() = runBlocking<Unit> {
        val repo = VaultRepository(FakeSecureStore()) { 1L }
        repo.load()
        val key = PairingCrypto.deriveSessionKey(PairingCrypto.generateKeyPair(), PairingCrypto.generateKeyPair().publicB64, channel)
        val account = dev.sid.klefki.model.Account("a1", "GitHub", "sid", null, "JBSWY3DPEHPK3PXP", dev.sid.klefki.totp.HashAlgorithm.SHA1, 6, 30, null, 0)
        repo.restore(Vault(accounts = listOf(account)))
        val handler = RequestHandler(repo, relay, System::currentTimeMillis)

        repo.addComputer(dev.sid.klefki.model.Computer(channel, "Chrome", relayUrl, b64u.encode(key), 1L))
        val req = Messages.json.encodeToString(RequestMsg.serializer(), RequestMsg("req", "id1", "https://github.com", System.currentTimeMillis()))
        relay.put(relayUrl, channel, Slot.REQ, PairingCrypto.seal(key, channel, Slot.REQ, req))
        val pending = handler.pending().single()

        val dead = deadRelayUrl()
        repo.removeComputer(channel)
        repo.addComputer(dev.sid.klefki.model.Computer(channel, "Chrome", dead, b64u.encode(key), 1L))
        assertTrue(handler.pending().isEmpty())
        assertEquals(SendResult.Failed("relay"), handler.send(pending.copy(computer = pending.computer.copy(relay = dead)), account))
    }
}
