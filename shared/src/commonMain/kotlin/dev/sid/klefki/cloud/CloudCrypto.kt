package dev.sid.klefki.cloud

import dev.whyoleg.cryptography.BinarySize.Companion.bits
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64

/** Chaves derivadas da raiz. `vaultId`, `writeToken` e `deleteToken` seguem em base64url sem padding (43 caracteres). */
class CloudKeys(val vaultId: String, val writeToken: String, val deleteToken: String, val encKey: ByteArray)

private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
private const val ROOT_BYTES = 16
private const val IV_BYTES = 12
private const val ENVELOPE_VERSION = 1

/** O envelope é de um formato mais novo que este app entende (não é falha de cifra nem de código). */
class NewerEnvelope(version: Int) : IllegalArgumentException("envelope version $version not supported")

// encryptWithIv é "delicate": o IV público vem sempre de CryptographyRandom; fixo só no overload internal dos vetores.
/** Protocolo da nuvem (docs do plano 7): HKDF-SHA256 da raiz e AES-256-GCM com `vaultId` e versão como AAD. */
@OptIn(DelicateCryptographyApi::class)
object CloudCrypto {
    fun newRoot(): ByteArray = CryptographyRandom.nextBytes(ROOT_BYTES)

    suspend fun keys(root: ByteArray): CloudKeys {
        require(root.size == ROOT_BYTES) { "root must be $ROOT_BYTES bytes" }
        suspend fun derive(info: String) = CryptographyProvider.Default.get(HKDF).secretDerivation(
            digest = SHA256,
            outputSize = 256.bits,
            salt = null,
            info = "klefki/cloud/$info".encodeToByteArray(),
        ).deriveSecretToByteArray(root)
        return CloudKeys(
            vaultId = b64u.encode(derive("id")),
            writeToken = b64u.encode(derive("write")),
            deleteToken = b64u.encode(derive("delete")),
            encKey = derive("enc"),
        )
    }

    /** Envelope JSON `{"v":1,"iv":<b64u>,"ct":<b64u>}`; `ct` inclui a tag. */
    suspend fun seal(keys: CloudKeys, version: Int, plain: ByteArray): String = seal(keys, version, plain, CryptographyRandom.nextBytes(IV_BYTES))

    internal suspend fun seal(keys: CloudKeys, version: Int, plain: ByteArray, iv: ByteArray): String {
        require(iv.size == IV_BYTES) { "iv must be $IV_BYTES bytes" }
        val ct = cipher(keys).encryptWithIv(iv, plain, aad(keys, version))
        return """{"v":1,"iv":"${b64u.encode(iv)}","ct":"${b64u.encode(ct)}"}"""
    }

    /** Falha (exceção) se o envelope for inválido, adulterado ou de outra versão. */
    suspend fun open(keys: CloudKeys, version: Int, envelope: String): ByteArray {
        val obj: JsonObject = Json.parseToJsonElement(envelope).jsonObject
        val v = obj.getValue("v").jsonPrimitive.int
        if (v > ENVELOPE_VERSION) throw NewerEnvelope(v)
        require(v == ENVELOPE_VERSION) { "envelope version not supported" }
        val iv = b64u.decode(obj.getValue("iv").jsonPrimitive.content)
        require(iv.size == IV_BYTES) { "iv must be $IV_BYTES bytes" }
        return cipher(keys).decryptWithIv(iv, b64u.decode(obj.getValue("ct").jsonPrimitive.content), aad(keys, version))
    }

    private suspend fun cipher(keys: CloudKeys) =
        CryptographyProvider.Default.get(AES.GCM).keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, keys.encKey).cipher()

    private fun aad(keys: CloudKeys, version: Int) = "klefki/cloud|${keys.vaultId}|$version".encodeToByteArray()
}
