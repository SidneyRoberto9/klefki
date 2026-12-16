package dev.sid.klefki.pairing

import dev.sid.klefki.model.Account

/** Conta × site: o emissor da conta contra o primeiro rótulo do domínio registrável da origem do pedido. */
object DomainMatch {
    // ponytail: tabela curta; trocar pela Public Suffix List se aparecer site errado.
    private val twoPartSuffixes = setOf(
        "com.br", "net.br", "org.br", "gov.br", "co.uk", "org.uk", "ac.uk", "com.au", "co.jp", "com.mx", "com.ar",
    )

    // emissor normalizado -> outros rótulos de site que a mesma conta atende.
    private val aliases = mapOf(
        "aws" to setOf("amazon"),
        "microsoft" to setOf("live", "microsoftonline", "outlook"),
        "google" to setOf("youtube"),
        "x" to setOf("twitter"),
    )

    private const val ACCENTED = "àáâãäåçèéêëìíîïñòóôõöùúûüýÿ"
    private const val PLAIN = "aaaaaaceeeeiiiinooooouuuuyy"

    /** eTLD+1 de [origin] (ex. `https://accounts.google.com` -> `google.com`); null se não houver host. */
    fun registrableDomain(origin: String): String? {
        val host = host(origin) ?: return null
        if (host.startsWith("[") || host.all { it.isDigit() || it == '.' }) return host
        val parts = host.split('.')
        if (parts.size <= 2) return host
        val two = parts.takeLast(2).joinToString(".")
        return if (two in twoPartSuffixes) parts.takeLast(3).joinToString(".") else two
    }

    /** O host de [origin], em minúsculas e sem porta; null para origem sem esquema ou sem host (ex. "null"). */
    internal fun host(origin: String): String? {
        if ("://" !in origin) return null
        val authority = origin.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        val host = if (hostPort.startsWith("[")) hostPort.substringBefore(']') + "]" else hostPort.substringBefore(':')
        return host.lowercase().trimEnd('.').ifEmpty { null }
    }

    /** A escolha lembrada para o domínio, se a conta ainda existe; senão todas as contas cujo emissor atende o site. */
    fun candidates(origin: String, accounts: List<Account>, siteChoices: Map<String, String>): List<Account> {
        val domain = registrableDomain(origin) ?: return emptyList()
        accounts.firstOrNull { it.id == siteChoices[domain] }?.let { return listOf(it) }
        val label = domain.substringBefore('.')
        return accounts.filter {
            val issuer = normalize(it.issuer)
            issuer.isNotEmpty() && (issuer == label || label in aliases[issuer].orEmpty())
        }
    }

    // Minúsculas, sem acentos, espaços e pontuação. (Sem java.text.Normalizer: isto é commonMain.)
    private fun normalize(s: String) = buildString {
        for (c in s.lowercase()) {
            val i = ACCENTED.indexOf(c)
            val n = if (i >= 0) PLAIN[i] else c
            if (n.isLetterOrDigit()) append(n)
        }
    }
}
