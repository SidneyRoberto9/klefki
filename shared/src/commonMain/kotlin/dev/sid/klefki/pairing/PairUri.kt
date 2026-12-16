package dev.sid.klefki.pairing

data class PairInfo(val relay: String, val channel: String, val extensionPub: String, val name: String)

/** `klefki://pair?v=1&r=<repasse>&c=<canal>&k=<chave da extensão>&n=<nome>` (ver protocol/README.md). */
object PairUri {
    private const val PREFIX = "klefki://pair?"
    private val channelRe = Regex("^[A-Za-z0-9_-]{22}$")

    fun parse(uri: String): Result<PairInfo> {
        if (!uri.startsWith(PREFIX)) return Result.failure(invalid())
        val q = HashMap<String, String>()
        try {
            uri.removePrefix(PREFIX).substringBefore('#').split('&').forEach {
                val key = decode(it.substringBefore('='))
                if (key !in q) q[key] = decode(it.substringAfter('=', ""))
            }
        } catch (e: IllegalArgumentException) {
            return Result.failure(e)
        }
        val relay = q["r"]
        val channel = q["c"]
        val pub = q["k"]
        val name = q["n"]
        if (q["v"] != "1" || relay.isNullOrEmpty() || pub.isNullOrEmpty() || name == null) {
            return Result.failure(invalid())
        }
        if (channel == null || !channelRe.matches(channel)) return Result.failure(invalid())
        return Result.success(PairInfo(relay, channel, pub, name))
    }

    private fun invalid() = IllegalArgumentException("invalid klefki v1 pair uri")

    // Como URLSearchParams: "+" é espaço e %XX são bytes UTF-8.
    private fun decode(s: String): String {
        val out = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '%' -> {
                    val b = s.substring(i + 1, minOf(i + 3, s.length)).takeIf { it.length == 2 }?.toIntOrNull(16)
                    require(b != null) { "bad percent escape" }
                    out.add(b.toByte())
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
