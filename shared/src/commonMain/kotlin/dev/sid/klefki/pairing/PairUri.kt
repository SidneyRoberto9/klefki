package dev.sid.klefki.pairing

import kotlin.io.encoding.Base64

data class PairInfo(val relay: String, val channel: String, val extensionPub: String, val name: String)

/** `klefki://pair?v=1&r=<repasse>&c=<canal>&k=<chave da extensão>&n=<nome>` (ver protocol/README.md). */
object PairUri {
    private const val PREFIX = "klefki://pair?"
    private val channelRe = Regex("^[A-Za-z0-9_-]{22}$")
    private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    // Como `normalizeRelay` da extensão: https, ou http só para a máquina local; sem usuário, query nem fragmento.
    private val relayRe = Regex("^(https://[^/?#@\\s]+|http://(localhost|127\\.0\\.0\\.1)(:\\d+)?)(/[^?#\\s]*)?$")

    fun parse(uri: String): Result<PairInfo> {
        if (!uri.startsWith(PREFIX)) return Result.failure(invalid())
        val q = HashMap<String, String>()
        try {
            uri.removePrefix(PREFIX).substringBefore('#').split('&').forEach {
                val key = decode(it.substringBefore('='))
                if (key !in q) q[key] = decode(it.substringAfter('=', ""))
            }
        } catch (e: Exception) {
            // decodeToString lança CharacterCodingException (IOException) na JVM; qualquer entrada malformada vira falha.
            return Result.failure(e)
        }
        val relay = q["r"]
        val channel = q["c"]
        val pub = q["k"]
        val name = q["n"]
        if (q["v"] != "1" || relay.isNullOrEmpty() || pub.isNullOrEmpty() || name == null) {
            return Result.failure(invalid())
        }
        if (channel == null || !channelRe.matches(channel) || !relayRe.matches(relay) || !isUncompressedPoint(pub)) {
            return Result.failure(invalid())
        }
        return Result.success(PairInfo(relay, channel, pub, cleanName(name)))
    }

    // Ponto P-256 não comprimido: 65 bytes, o primeiro é 4.
    private fun isUncompressedPoint(k: String): Boolean {
        val bytes = runCatching { b64u.decode(k) }.getOrNull() ?: return false
        return bytes.size == 65 && bytes[0] == 4.toByte()
    }

    // Como `cleanName` da extensão: sem caracteres de controle, no máximo 64 caracteres.
    private fun cleanName(n: String) = n.filterNot { it.isISOControl() }.trim().take(64).ifEmpty { "Celular" }

    private fun invalid() = IllegalArgumentException("invalid klefki v1 pair uri")

    // Como URLSearchParams: "+" é espaço e %XX são bytes UTF-8.
    private fun decode(s: String): String {
        val out = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '%' -> {
                    val hex = s.substring(i + 1, minOf(i + 3, s.length))
                    require(hex.length == 2 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                        "bad percent escape"
                    }
                    out.add(hex.toInt(16).toByte())
                    i += 3
                }
                c == '+' -> {
                    out.add(' '.code.toByte())
                    i++
                }
                else -> {
                    out.addAll(c.toString().encodeToByteArray().toList())
                    i++
                }
            }
        }
        return out.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }
}
