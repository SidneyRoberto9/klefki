package dev.sid.klefki.totp

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.HMAC
import dev.whyoleg.cryptography.algorithms.SHA1
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.algorithms.SHA512

enum class HashAlgorithm { SHA1, SHA256, SHA512 }

class TotpParams(
    val secret: ByteArray,
    val algorithm: HashAlgorithm = HashAlgorithm.SHA1,
    val digits: Int = 6,
    val periodSeconds: Int = 30,
) {
    init {
        require(secret.isNotEmpty()) { "Não foi possível usar um segredo vazio." }
        require(digits in DIGITS) { "Não foi possível usar essa quantidade de dígitos." }
        require(periodSeconds in PERIODS) { "Não foi possível usar esse período." }
    }

    companion object {
        /** O que o gerador aceita (esquema 2 do cofre): o QR, os importadores e a entrada manual seguem estes limites. */
        val DIGITS = 6..10
        val PERIODS = 15..120
    }

    override fun equals(other: Any?) = other is TotpParams &&
        secret.contentEquals(other.secret) && algorithm == other.algorithm &&
        digits == other.digits && periodSeconds == other.periodSeconds

    override fun hashCode() =
        ((secret.contentHashCode() * 31 + algorithm.hashCode()) * 31 + digits) * 31 + periodSeconds

    fun copy(
        secret: ByteArray = this.secret,
        algorithm: HashAlgorithm = this.algorithm,
        digits: Int = this.digits,
        periodSeconds: Int = this.periodSeconds,
    ) = TotpParams(secret, algorithm, digits, periodSeconds)
}

@OptIn(DelicateCryptographyApi::class) // SHA1 is mandated by RFC 6238
object Totp {
    private val hmac = CryptographyProvider.Default.get(HMAC)

    /** How many HMAC keys were decoded; tests use it to see that a generator reuses its key. A plain counter: only tests read it. */
    internal var keyDecodes = 0
        private set

    fun code(params: TotpParams, epochSeconds: Long): String = TotpGenerator(params).code(epochSeconds)

    internal fun decodeKey(params: TotpParams): HMAC.Key {
        keyDecodes++
        val digest = when (params.algorithm) {
            HashAlgorithm.SHA1 -> SHA1
            HashAlgorithm.SHA256 -> SHA256
            HashAlgorithm.SHA512 -> SHA512
        }
        return hmac.keyDecoder(digest).decodeFromByteArrayBlocking(HMAC.Key.Format.RAW, params.secret)
    }
}

/**
 * The codes of one account. The HMAC key is decoded once, when this is built, and every [code] reuses it, so the next
 * period window of the same account costs one signature and no key decoding. Holds the secret: drop it when the vault locks.
 */
class TotpGenerator(private val params: TotpParams) {
    private val key = Totp.decodeKey(params)

    fun code(epochSeconds: Long): String {
        val counter = epochSeconds / params.periodSeconds
        val message = ByteArray(8) { (counter shr (56 - 8 * it)).toByte() }
        val h = key.signatureGenerator().generateSignatureBlocking(message)
        val offset = h.last().toInt() and 0x0F
        val bin = ((h[offset].toInt() and 0x7F) shl 24) or
            ((h[offset + 1].toInt() and 0xFF) shl 16) or
            ((h[offset + 2].toInt() and 0xFF) shl 8) or
            (h[offset + 3].toInt() and 0xFF)
        var mod = 1L
        repeat(params.digits) { mod *= 10 }
        return (bin % mod).toString().padStart(params.digits, '0')
    }
}
