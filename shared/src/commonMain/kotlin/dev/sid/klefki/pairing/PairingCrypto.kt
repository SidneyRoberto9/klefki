package dev.sid.klefki.pairing

import dev.whyoleg.cryptography.BinarySize.Companion.bits
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlin.io.encoding.Base64

enum class Slot(val wire: String) { PAIR("pair"), REQ("req"), RES("res") }

/** Par ECDH P-256 do app. A privada só serve para derivar a chave de sessão; ninguém a guarda. */
class EcKeyPair internal constructor(internal val privateKey: ECDH.PrivateKey, val publicB64: String) {
    internal companion object {
        // Para os testes dos vetores: carrega a chave privada de um PKCS#8 (DER).
        internal suspend fun fromPkcs8(der: ByteArray): EcKeyPair {
            val priv = ecdh.privateKeyDecoder(EC.Curve.P256).decodeFromByteArray(EC.PrivateKey.Format.DER, der)
            return EcKeyPair(priv, publicOf(priv.getPublicKey()))
        }
    }
}

private val ecdh get() = CryptographyProvider.Default.get(ECDH)
private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
private const val IV_BYTES = 12
private const val TAG_BYTES = 16
private const val PUBLIC_BYTES = 65

private suspend fun publicOf(key: ECDH.PublicKey) = b64u.encode(key.encodeToByteArray(EC.PublicKey.Format.RAW))

// encryptWithIv é "delicate": o IV vem de CryptographyRandom (12 bytes novos por selo); fixo só nos testes dos vetores.
/** Protocolo v1 (protocol/README.md): ECDH P-256, HKDF-SHA256 e AES-256-GCM com o canal e o slot como AAD. */
@OptIn(DelicateCryptographyApi::class)
object PairingCrypto {
    suspend fun generateKeyPair(): EcKeyPair {
        val pair = ecdh.keyPairGenerator(EC.Curve.P256).generateKey()
        return EcKeyPair(pair.privateKey, publicOf(pair.publicKey))
    }

    /** HKDF-SHA256(ikm = ECDH, salt = canal decodificado, info = "klefki/v1") -> 32 bytes. */
    suspend fun deriveSessionKey(priv: EcKeyPair, peerPubB64: String, channel: String): ByteArray {
        val raw = b64u.decode(peerPubB64)
        require(raw.size == PUBLIC_BYTES && raw[0] == 4.toByte()) { "public key must be uncompressed P-256" }
        val peer = ecdh.publicKeyDecoder(EC.Curve.P256).decodeFromByteArray(EC.PublicKey.Format.RAW, raw)
        val ikm = priv.privateKey.sharedSecretGenerator().generateSharedSecretToByteArray(peer)
        return CryptographyProvider.Default.get(HKDF).secretDerivation(
            digest = SHA256,
            outputSize = 256.bits,
            salt = b64u.decode(channel),
            info = "klefki/v1".encodeToByteArray(),
        ).deriveSecretToByteArray(ikm)
    }

    /** `base64url(iv ‖ ciphertext ‖ tag)`. [json] já é o texto claro (JSON). */
    suspend fun seal(key: ByteArray, channel: String, slot: Slot, json: String, iv: ByteArray? = null): String {
        val nonce = iv ?: CryptographyRandom.nextBytes(IV_BYTES)
        require(nonce.size == IV_BYTES) { "iv must be $IV_BYTES bytes" }
        val ct = cipher(key).encryptWithIv(nonce, json.encodeToByteArray(), aad(channel, slot))
        return b64u.encode(nonce + ct)
    }

    /** Falha (exceção) se o blob for curto, adulterado, ou de outro canal ou slot. */
    suspend fun open(key: ByteArray, channel: String, slot: Slot, blob: String): String {
        val raw = b64u.decode(blob)
        require(raw.size >= IV_BYTES + TAG_BYTES) { "blob too short" }
        val pt = cipher(key).decryptWithIv(
            raw.copyOfRange(0, IV_BYTES),
            raw.copyOfRange(IV_BYTES, raw.size),
            aad(channel, slot),
        )
        return pt.decodeToString()
    }

    private suspend fun cipher(key: ByteArray) =
        CryptographyProvider.Default.get(AES.GCM).keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, key).cipher()

    private fun aad(channel: String, slot: Slot) = "klefki/v1|$channel|${slot.wire}".encodeToByteArray()
}
