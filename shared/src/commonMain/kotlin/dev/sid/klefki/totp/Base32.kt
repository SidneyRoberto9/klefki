package dev.sid.klefki.totp

object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /**
     * Tira espaços, hífens e caracteres de largura zero (U+200B..U+200D, U+FEFF) e põe só a..z em maiúsculas:
     * `uppercaseChar()` transformaria `ı` em `I` e `ſ` em `S`, que passariam por letras Base32.
     */
    fun normalize(text: String): String = text
        .filterNot { it.isWhitespace() || it == '-' || it in '\u200B'..'\u200D' || it == '\uFEFF' }
        .map { if (it in 'a'..'z') it - 32 else it }
        .joinToString("")

    fun decode(text: String): ByteArray {
        val clean = normalize(text).trimEnd('=')
        val out = ArrayList<Byte>(clean.length * 5 / 8)
        var buffer = 0
        var bits = 0
        for (c in clean) {
            val v = ALPHABET.indexOf(c)
            require(v >= 0) { "Caractere inválido em Base32: '$c'." }
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.add((buffer shr bits).toByte())
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return out.toByteArray()
    }

    fun encode(bytes: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                sb.append(ALPHABET[(buffer shr bits) and 31])
            }
            buffer = buffer and ((1 shl bits) - 1)
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }
}
