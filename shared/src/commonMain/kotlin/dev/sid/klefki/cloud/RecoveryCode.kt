package dev.sid.klefki.cloud

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256

sealed class RecoveryCodeError(message: String) : Exception(message) {
    class WrongCount(val count: Int) : RecoveryCodeError("O código tem ${RecoveryCode.WORDS} palavras; você digitou $count.")

    class UnknownWord(val index: Int, val word: String) : RecoveryCodeError("A palavra $index (\"$word\") não está na lista.")

    object Checksum : RecoveryCodeError("Uma das palavras está errada. Confira a ordem e a grafia.")
}

/** As 12 palavras BIP-39 (português) são a raiz de 16 bytes mais 4 bits de checksum (SHA-256), em 12 × 11 bits. */
object RecoveryCode {
    const val WORDS = 12
    private const val ROOT_BYTES = 16
    private const val CHECKSUM_MASK = 0xF0 // 4 bits: tamanho da raiz em bits / 32
    private const val WORD_BITS = 11
    private val index = BIP39_WORDS.withIndex().associate { (i, w) -> w to i }

    fun encode(root: ByteArray): List<String> {
        require(root.size == ROOT_BYTES) { "root must be $ROOT_BYTES bytes" }
        val all = root + checksum(root)
        return List(WORDS) { w ->
            var n = 0
            repeat(WORD_BITS) { b ->
                val bit = w * WORD_BITS + b
                n = (n shl 1) or ((all[bit / 8].toInt() shr (7 - bit % 8)) and 1)
            }
            BIP39_WORDS[n]
        }
    }

    /** Lança [RecoveryCodeError]. As palavras já devem estar normalizadas (veja [parse]). */
    fun decode(words: List<String>): ByteArray {
        if (words.size != WORDS) throw RecoveryCodeError.WrongCount(words.size)
        val all = ByteArray(ROOT_BYTES + 1)
        words.forEachIndexed { w, word ->
            val n = index[word] ?: throw RecoveryCodeError.UnknownWord(w + 1, word)
            repeat(WORD_BITS) { b ->
                if ((n shr (WORD_BITS - 1 - b)) and 1 == 1) {
                    val bit = w * WORD_BITS + b
                    all[bit / 8] = (all[bit / 8].toInt() or (1 shl (7 - bit % 8))).toByte()
                }
            }
        }
        val root = all.copyOf(ROOT_BYTES)
        if ((all[ROOT_BYTES].toInt() xor checksum(root).toInt()) and CHECKSUM_MASK != 0) throw RecoveryCodeError.Checksum
        return root
    }

    /** Separa por espaços e quebras de linha, em minúsculas e sem acentos. */
    fun parse(text: String): List<String> =
        text.lowercase().map { ACCENTS[it] ?: it }.joinToString("").split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun checksum(root: ByteArray) = CryptographyProvider.Default.get(SHA256).hasher().hashBlocking(root)[0]

    private val ACCENTS = "áàâãäéèêëíìîïóòôõöúùûüçñ".zip("aaaaaeeeeiiiiooooouuuucn").toMap()
}
