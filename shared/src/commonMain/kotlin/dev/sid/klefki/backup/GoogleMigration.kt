package dev.sid.klefki.backup

import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import kotlin.io.encoding.Base64

internal object GoogleMigration {
    private const val PREFIX = "otpauth-migration://"

    fun parse(uri: String): ImportReport {
        val text = uri.trim()
        if (!text.startsWith(PREFIX, ignoreCase = true)) throw ImportError.BadMigration
        val query = text.substringAfter('?', "").substringBefore('#')
        val data = query.split('&').firstOrNull { it.substringBefore('=') == "data" }
            ?.substringAfter('=', "")?.takeIf { it.isNotEmpty() } ?: throw ImportError.BadMigration
        return try {
            payload(base64(percentDecode(data)))
        } catch (e: ImportError) {
            throw e
        } catch (e: Exception) {
            throw ImportError.BadMigration
        }
    }

    // A literal '+' stays '+': standard base64 is not form-encoded.
    internal fun percentDecode(s: String): String {
        val out = ArrayList<Byte>(s.length)
        var i = 0
        while (i < s.length) {
            val hex = if (s[i] == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (hex != null) {
                out.add(hex.toByte())
                i += 3
            } else {
                out.add(s[i].code.toByte())
                i++
            }
        }
        return out.toByteArray().decodeToString()
    }

    private fun base64(s: String): ByteArray {
        val clean = s.trim().trimEnd('=').replace('-', '+').replace('_', '/')
        return Base64.Default.decode(clean + "=".repeat((4 - clean.length % 4) % 4))
    }

    private fun payload(bytes: ByteArray): ImportReport {
        val out = ReportBuilder()
        var size = 0L
        var index = 0L
        var id = 0L
        val r = Reader(bytes)
        while (r.hasMore()) {
            val (field, wire) = r.tag()
            when {
                field == 1 && wire == 2 -> otp(r.bytes(), out)
                field == 3 && wire == 0 -> size = r.varint()
                field == 4 && wire == 0 -> index = r.varint()
                field == 5 && wire == 0 -> id = r.varint()
                else -> r.skip(wire)
            }
        }
        // Um lote de um QR só não tem o que avisar; o índice vem de 0 no protocolo e aparece de 1.
        return out.build(if (size > 1 && index in 0 until size) Batch(index.toInt() + 1, size.toInt()) else null, id)
    }

    private fun otp(bytes: ByteArray, out: ReportBuilder) {
        var secret = ByteArray(0)
        var name = ""
        var issuer = ""
        var algorithm = 0L
        var digits = 0L
        var type = 0L
        val r = Reader(bytes)
        while (r.hasMore()) {
            val (field, wire) = r.tag()
            when {
                field == 1 && wire == 2 -> secret = r.bytes()
                field == 2 && wire == 2 -> name = r.bytes().decodeToString()
                field == 3 && wire == 2 -> issuer = r.bytes().decodeToString()
                field == 4 && wire == 0 -> algorithm = r.varint()
                field == 5 && wire == 0 -> digits = r.varint()
                field == 6 && wire == 0 -> type = r.varint()
                else -> r.skip(wire)
            }
        }
        var label = name.trim()
        var org = issuer.trim()
        val colon = label.indexOf(':')
        if (colon >= 0 && (org.isEmpty() || label.substring(0, colon).trim() == org)) {
            if (org.isEmpty()) org = label.substring(0, colon).trim()
            label = label.substring(colon + 1).trim()
        }
        out.take(skippedLabel(org, label)) {
            if (type == 1L) hotpRejected()
            if (type > 2L) rejected("tipo não reconhecido")
            if (secret.isEmpty()) secretRejected(empty = true)
            val hash = when (algorithm) {
                0L, 1L -> HashAlgorithm.SHA1
                2L -> HashAlgorithm.SHA256
                3L -> HashAlgorithm.SHA512
                4L -> algorithmRejected("MD5")
                else -> algorithmRejected(null)
            }
            val length = when (digits) {
                0L, 1L -> 6
                2L -> 8
                else -> rejected("essa quantidade de dígitos não é suportada")
            }
            ParsedAccount(org, label, TotpParams(secret, hash, length, 30))
        }
    }

    private class Reader(private val b: ByteArray) {
        private var pos = 0

        fun hasMore() = pos < b.size

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                require(pos < b.size && shift < 70)
                val v = b[pos++].toInt()
                result = result or ((v and 0x7F).toLong() shl shift)
                if (v and 0x80 == 0) return result
                shift += 7
            }
        }

        fun tag(): Pair<Int, Int> {
            val t = varint()
            return (t shr 3).toInt() to (t and 7).toInt()
        }

        fun bytes(): ByteArray {
            val n = varint()
            require(n in 0..(b.size - pos).toLong())
            return b.copyOfRange(pos, pos + n.toInt()).also { pos += n.toInt() }
        }

        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> advance(8)
                2 -> bytes()
                5 -> advance(4)
                else -> throw IllegalArgumentException()
            }
        }

        private fun advance(n: Int) {
            require(pos + n <= b.size)
            pos += n
        }
    }
}
