package dev.sid.klefki.cloud

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

// protocol/cloud-vectors.json vem de tools/cloud-vectors.mjs (só node:crypto): o Node é a fonte da verdade, o app o reproduz.
class CloudCryptoTest {
    private val protocol: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "protocol/cloud-vectors.json").exists()) dir = dir.parentFile
        File(checkNotNull(dir) { "protocol/cloud-vectors.json não encontrado" }, "protocol")
    }
    private val v: JsonObject = Json.parseToJsonElement(File(protocol, "cloud-vectors.json").readText()).jsonObject

    private fun unhex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private fun JsonObject.s(name: String) = getValue(name).jsonPrimitive.content

    @Test
    fun wordsAndKeysMatchTheVectors() = runTest {
        val cases = v.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(3, cases.size)
        cases.forEach { c ->
            val root = unhex(c.s("rootHex"))
            assertEquals(c.getValue("words").jsonArray.map { it.jsonPrimitive.content }, RecoveryCode.encode(root))
            assertContentEquals(root, RecoveryCode.decode(RecoveryCode.parse(c.getValue("words").jsonArray.joinToString(" ") { it.jsonPrimitive.content })))
            val keys = CloudCrypto.keys(root)
            assertEquals(c.s("vaultId"), keys.vaultId)
            assertEquals(c.s("writeToken"), keys.writeToken)
            assertEquals(c.s("deleteToken"), keys.deleteToken)
            assertEquals(c.s("encKeyHex"), hex(keys.encKey))
            assertEquals(43, keys.vaultId.length)
        }
    }

    @Test
    fun theBlobVectorOpensAndAWrongVersionDoesNot() = runTest {
        val b = v.getValue("blob").jsonObject
        val keys = CloudCrypto.keys(unhex(b.s("rootHex")))
        val version = b.s("version").toInt()
        assertEquals(b.s("plain"), CloudCrypto.open(keys, version, b.s("envelope")).decodeToString())
        assertFailsWith<Exception> { CloudCrypto.open(keys, version + 1, b.s("envelope")) }
        assertEquals(b.s("envelope"), CloudCrypto.seal(keys, version, b.s("plain").encodeToByteArray(), unhex(b.s("ivHex"))))
    }

    @Test
    fun sealUsesARandomIvAndRoundTrips() = runTest {
        val keys = CloudCrypto.keys(CloudCrypto.newRoot())
        val a = CloudCrypto.seal(keys, 1, "oi".encodeToByteArray())
        val b = CloudCrypto.seal(keys, 1, "oi".encodeToByteArray())
        assertNotEquals(a, b)
        assertEquals("oi", CloudCrypto.open(keys, 1, a).decodeToString())
    }

    @Test
    fun bip39WordsEqualTheProtocolFile() {
        assertEquals(File(protocol, "bip39-portuguese.txt").readLines().filter { it.isNotEmpty() }, BIP39_WORDS)
        assertEquals(2048, BIP39_WORDS.toSet().size)
    }
}
