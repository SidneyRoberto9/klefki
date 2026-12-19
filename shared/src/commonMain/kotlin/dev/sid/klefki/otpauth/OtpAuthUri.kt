package dev.sid.klefki.otpauth

import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams

sealed class OtpAuthError(message: String) : Exception(message) {
    data object NotOtpAuth : OtpAuthError("Não foi possível ler o QR.")
    data object Hotp : OtpAuthError("Não foi possível usar contas HOTP.")
    data object MissingSecret : OtpAuthError("Não foi possível encontrar a chave secreta.")
    data object BadSecret : OtpAuthError("Não foi possível ler a chave secreta.")
    data class BadParameter(val name: String) : OtpAuthError("Não foi possível usar o parâmetro ${parameterLabel(name)}.")
}

private fun parameterLabel(name: String) = when (name) {
    "digits" -> "dígitos"
    "period" -> "período"
    "algorithm" -> "algoritmo"
    else -> name
}

data class ParsedAccount(
    val issuer: String,
    val label: String,
    val params: TotpParams,
    val nickname: String? = null,
)

object OtpAuthUri {
    private const val PREFIX = "otpauth://"
    private const val HEX = "0123456789ABCDEF"

    fun parse(uri: String): Result<ParsedAccount> = runCatching {
        if (!uri.startsWith(PREFIX, ignoreCase = true)) throw OtpAuthError.NotOtpAuth
        val rest = uri.substring(PREFIX.length).substringBefore('#')
        val type = rest.substringBefore('/').lowercase()
        if (type == "hotp") throw OtpAuthError.Hotp
        if (type != "totp") throw OtpAuthError.NotOtpAuth

        val path = rest.substringAfter('/', "").substringBefore('?')
        val query = rest.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate {
            decode(it.substringBefore('='), false) to it.substringAfter('=', "")
        }

        val secretText = query["secret"]?.let { decode(it, false) }?.takeIf { it.isNotBlank() } ?: throw OtpAuthError.MissingSecret
        val secret = try {
            Base32.decode(secretText)
        } catch (e: IllegalArgumentException) {
            throw OtpAuthError.BadSecret
        }
        if (secret.isEmpty()) throw OtpAuthError.BadSecret

        val algorithm = query["algorithm"]?.let { decode(it, false) }?.let { v ->
            HashAlgorithm.entries.firstOrNull { it.name == v.uppercase() } ?: throw OtpAuthError.BadParameter("algorithm")
        } ?: HashAlgorithm.SHA1
        val digits = query["digits"]?.let { decode(it, false) }?.let { v -> v.toIntOrNull()?.takeIf { it in TotpParams.DIGITS } ?: throw OtpAuthError.BadParameter("digits") } ?: 6
        val period = query["period"]?.let { decode(it, false) }?.let { v -> v.toIntOrNull()?.takeIf { it in TotpParams.PERIODS } ?: throw OtpAuthError.BadParameter("period") } ?: 30

        val sep = Regex(":|%3A", RegexOption.IGNORE_CASE).find(path)
        val prefix = sep?.let { decode(path.substring(0, it.range.first), true).trim() } ?: ""
        val label = decode(sep?.let { path.substring(it.range.last + 1) } ?: path, true).trim()
        val issuer = query["issuer"]?.let { decode(it, true) }?.takeIf { it.isNotBlank() } ?: prefix

        ParsedAccount(issuer, label, TotpParams(secret, algorithm, digits, period))
    }.recoverCatching { if (it is OtpAuthError) throw it else throw OtpAuthError.NotOtpAuth }

    fun format(account: ParsedAccount): String {
        val p = account.params
        val path = if (account.issuer.isEmpty() || ':' in account.issuer) ":${encode(account.label)}" else "${encode(account.issuer)}:${encode(account.label)}"
        val issuerParam = if (account.issuer.isEmpty()) "" else "&issuer=${encode(account.issuer)}"
        return "otpauth://totp/$path?secret=${Base32.encode(p.secret)}$issuerParam" +
            "&algorithm=${p.algorithm.name}&digits=${p.digits}&period=${p.periodSeconds}"
    }

    private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun decode(s: String, plusIsSpace: Boolean): String {
        val out = ArrayList<Byte>(s.length)
        val run = StringBuilder()
        fun flush() {
            out.addAll(run.toString().encodeToByteArray().toList())
            run.clear()
        }
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length && isHex(s[i + 1]) && isHex(s[i + 2])) {
                flush()
                out.add(s.substring(i + 1, i + 3).toInt(16).toByte())
                i += 3
            } else {
                run.append(if (c == '+' && plusIsSpace) ' ' else c)
                i++
            }
        }
        flush()
        return out.toByteArray().decodeToString()
    }

    private fun encode(s: String): String = buildString {
        for (b in s.encodeToByteArray()) {
            val c = (b.toInt() and 0xFF).toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~") append(c)
            else append('%').append(HEX[(b.toInt() shr 4) and 0xF]).append(HEX[b.toInt() and 0xF])
        }
    }
}
