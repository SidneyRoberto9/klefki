package dev.sid.klefki.pairing

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// Os vetores de protocol/vectors.json são a fonte da verdade: a extensão (TypeScript) os gera, o app (Kotlin) os reproduz.
class PairingCryptoTest {
    private val v: JsonObject = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "protocol/vectors.json").exists()) dir = dir.parentFile
        Json.parseToJsonElement(File(checkNotNull(dir) { "protocol/vectors.json não encontrado" }, "protocol/vectors.json").readText()).jsonObject
    }

    private fun s(name: String) = v.getValue(name).jsonPrimitive.content

    private fun b64u(text: String) = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(text)

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private suspend fun extensionKey() = EcKeyPair.fromPkcs8(b64u(s("extensionPrivPkcs8")))

    private suspend fun appKey() = EcKeyPair.fromPkcs8(b64u(s("appPrivPkcs8")))

    private suspend fun sessionKey() = PairingCrypto.deriveSessionKey(appKey(), s("extensionPub"), s("channel"))

    @Test
    fun keyPairsFromPkcs8ExposeTheVectorPublicKeys() = runTest {
        assertEquals(s("extensionPub"), extensionKey().publicB64)
        assertEquals(s("appPub"), appKey().publicB64)
    }

    @Test
    fun bothSidesDeriveTheVectorSessionKey() = runTest {
        val fromApp = PairingCrypto.deriveSessionKey(appKey(), s("extensionPub"), s("channel"))
        val fromExtension = PairingCrypto.deriveSessionKey(extensionKey(), s("appPub"), s("channel"))
        assertEquals(s("sessionKeyHex"), hex(fromApp))
        assertEquals(s("sessionKeyHex"), hex(fromExtension))
    }

    @Test
    fun generatedKeyPairsAgreeOnTheSessionKey() = runTest {
        val a = PairingCrypto.generateKeyPair()
        val b = PairingCrypto.generateKeyPair()
        val channel = s("channel")
        assertTrue(
            PairingCrypto.deriveSessionKey(a, b.publicB64, channel)
                .contentEquals(PairingCrypto.deriveSessionKey(b, a.publicB64, channel)),
        )
    }

    @Test
    fun openReturnsTheVectorJson() = runTest {
        val key = sessionKey()
        assertEquals(s("reqJson"), PairingCrypto.open(key, s("channel"), Slot.REQ, s("reqBlob")))
        assertEquals(s("resJson"), PairingCrypto.open(key, s("channel"), Slot.RES, s("resBlob")))
        assertEquals(s("pairPlain"), PairingCrypto.open(key, s("channel"), Slot.PAIR, s("pairM")))
    }

    // O JDK recusa selar duas vezes com a mesma chave e o mesmo IV no mesmo Cipher (guarda contra reuso de IV).
    // Os três vetores usam o mesmo IV, então um selo com IV aleatório entre eles faz o Cipher reiniciar.
    @Test
    fun sealWithTheVectorIvReproducesTheVectorBlobs() = runTest {
        val key = sessionKey()
        val channel = s("channel")
        val iv = s("ivHex").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals(s("reqBlob"), PairingCrypto.seal(key, channel, Slot.REQ, s("reqJson"), iv))
        PairingCrypto.seal(key, channel, Slot.REQ, s("reqJson"))
        assertEquals(s("resBlob"), PairingCrypto.seal(key, channel, Slot.RES, s("resJson"), iv))
        PairingCrypto.seal(key, channel, Slot.REQ, s("reqJson"))
        assertEquals(s("pairM"), PairingCrypto.seal(key, channel, Slot.PAIR, s("pairPlain"), iv))
    }

    @Test
    fun sealWithoutIvRoundTripsAndNeverRepeats() = runTest {
        val key = sessionKey()
        val a = PairingCrypto.seal(key, s("channel"), Slot.REQ, s("reqJson"))
        val b = PairingCrypto.seal(key, s("channel"), Slot.REQ, s("reqJson"))
        assertTrue(a != b)
        assertEquals(s("reqJson"), PairingCrypto.open(key, s("channel"), Slot.REQ, a))
    }

    @Test
    fun openWithTheWrongSlotOrChannelFails() = runTest {
        val key = sessionKey()
        assertFailsWith<Exception> { PairingCrypto.open(key, s("channel"), Slot.RES, s("reqBlob")) }
        assertFailsWith<Exception> { PairingCrypto.open(key, "AAAAAAAAAAAAAAAAAAAAAA", Slot.REQ, s("reqBlob")) }
        assertFailsWith<Exception> { PairingCrypto.open(key, s("channel"), Slot.REQ, "AAAA") }
    }

    @Test
    fun messagesEncodeToTheVectorJson() {
        val req = Messages.json.decodeFromString<RequestMsg>(s("reqJson"))
        assertEquals(s("reqJson"), Messages.json.encodeToString(req))
        val res = Messages.json.decodeFromString<ResponseMsg>(s("resJson"))
        assertEquals(s("resJson"), Messages.json.encodeToString(res))
        val reject = ResponseMsg(t = "reject", id = res.id, r = "nomatch", ts = res.ts)
        assertEquals("""{"t":"reject","id":"${res.id}","r":"nomatch","ts":${res.ts}}""", Messages.json.encodeToString(reject))
        val pair = Messages.json.decodeFromString<PairMsg>(s("pairJson"))
        assertEquals(s("pairJson"), Messages.json.encodeToString(pair))
        val plain = Messages.json.decodeFromString<PairPlain>(s("pairPlain"))
        assertEquals(s("pairPlain"), Messages.json.encodeToString(plain))
        assertEquals(s("deviceName"), plain.n)
    }

    @Test
    fun pairBlobIsTheBase64UrlOfPairJson() {
        assertEquals(s("pairJson"), b64u(s("pairBlob")).decodeToString())
    }

    @Test
    fun parsesTheVectorPairUri() {
        val info = PairUri.parse(s("pairUri")).getOrThrow()
        assertEquals(s("relay"), info.relay)
        assertEquals(s("channel"), info.channel)
        assertEquals(s("extensionPub"), info.extensionPub)
        assertEquals(s("name"), info.name)
    }

    @Test
    fun rejectsInvalidPairUris() {
        val uri = s("pairUri")
        val bad = listOf(
            uri.replace("&c=${s("channel")}", ""),
            uri.replace("&r=", "&x="),
            uri.replace("&k=", "&x="),
            uri.replace("&n=", "&x="),
            uri.replace("v=1", "v=2"),
            uri.replace("klefki://", "https://"),
            uri.replace("//pair", "//other"),
            uri.replace(s("channel"), "curto"),
            uri.replace("&n=Chrome", "&n=%FF"),
            uri.replace("&k=", "&k=%C3"),
            uri.replace("&n=Chrome", "&n=%-1"),
            uri.replace("&n=Chrome", "&n=%+1"),
            uri.replace("&n=Chrome", "&n=%4"),
            uri.replace("&k=${s("extensionPub")}", "&k=${s("extensionPub").dropLast(4)}"),
            uri.replace("&k=${s("extensionPub")}", "&k=A${s("extensionPub").drop(1)}"),
            uri.replace("&k=${s("extensionPub")}", "&k=not*base64"),
            uri.replace("r=https%3A", "r=http%3A"),
            uri.replace("r=https%3A", "r=ftp%3A"),
            uri.replace("r=https%3A%2F%2F", "r=https%3A%2F%2Fuser%40"),
            "not a uri",
        )
        bad.forEach { assertTrue(PairUri.parse(it).isFailure, it) }
    }

    @Test
    fun acceptsPlainHttpOnlyForTheLocalMachine() {
        val uri = s("pairUri")
        val https = "r=${s("relay").replace(":", "%3A").replace("/", "%2F")}"
        listOf("http%3A%2F%2Flocalhost%3A8787", "http%3A%2F%2F127.0.0.1", "http%3A%2F%2F127.0.0.1%3A3000%2Fklefki").forEach {
            assertTrue(PairUri.parse(uri.replace(https, "r=$it")).isSuccess, it)
        }
        assertTrue(PairUri.parse(uri.replace(https, "r=http%3A%2F%2Flocalhost.evil.com")).isFailure)
    }
}
