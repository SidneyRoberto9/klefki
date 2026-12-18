package dev.sid.klefki.pairing

import dev.sid.klefki.model.Account

/** Conta × site: o emissor da conta (inteiro ou uma palavra dele) contra o primeiro rótulo do domínio registrável da origem do pedido. */
object DomainMatch {
    // ponytail: tabela curta; trocar pela Public Suffix List se aparecer site errado.
    private val twoPartSuffixes = setOf(
        "com.br", "net.br", "org.br", "gov.br", "co.uk", "org.uk", "ac.uk", "com.au", "co.jp", "com.mx", "com.ar",
        "com.tr", "org.tr", "net.tr", "gov.tr", "edu.tr", "co.in", "com.cn", "com.sg", "co.za", "com.co", "co.nz", "com.pt",
    )

    // Hospedagem compartilhada: o rótulo antes do sufixo é de um inquilino qualquer, nunca da marca.
    private val hostingSuffixes = setOf(
        "github.io", "gitlab.io", "vercel.app", "netlify.app", "pages.dev", "workers.dev", "herokuapp.com", "fly.dev",
        "web.app", "firebaseapp.com", "appspot.com", "blogspot.com", "wordpress.com", "azurewebsites.net", "onrender.com",
        "glitch.me", "repl.co", "ngrok.io", "myshopify.com", "cloudfront.net",
    )

    // Rótulos que não identificam marca nenhuma.
    private val genericLabels = setOf(
        "www", "web", "login", "signin", "accounts", "account", "auth", "sso", "id", "app", "apps", "secure", "mail",
        "my", "portal", "api", "com", "net", "org", "gov", "edu", "co",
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
        return if (two in twoPartSuffixes || two in hostingSuffixes) parts.takeLast(3).joinToString(".") else two
    }

    /** O host de [origin], em minúsculas e sem porta; null para origem sem esquema ou sem host (ex. "null"). */
    internal fun host(origin: String): String? {
        if ("://" !in origin) return null
        val authority = origin.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        val host = if (hostPort.startsWith("[")) hostPort.substringBefore(']') + "]" else hostPort.substringBefore(':')
        return host.lowercase().trimEnd('.').ifEmpty { null }
    }

    /** A chave de `siteChoices`: a escolha vale só para o computador ([channel]) em que o usuário a confirmou. */
    fun choiceKey(channel: String, origin: String) = "$channel $origin"

    /**
     * A conta lembrada para a origem exata do pedido (esquema, host e porta) vinda do computador [channel]
     * ([siteChoices] é chaveada por [choiceKey], nunca pelo domínio registrável, que junta inquilinos de hospedagem
     * compartilhada), se ela ainda existe; depois as contas ligadas a essa origem exata ([Account.sites]); por fim as
     * contas cujo emissor atende o site. Sem repetição.
     */
    fun candidates(channel: String, origin: String, accounts: List<Account>, siteChoices: Map<String, String>): List<Account> {
        val remembered = accounts.firstOrNull { it.id == siteChoices[choiceKey(channel, origin)] }
        val linked = accounts.filter { origin in it.sites }
        val domain = registrableDomain(origin) ?: return (listOfNotNull(remembered) + linked).distinct()
        val label = domain.substringBefore('.')
        val shared = domain.substringAfter('.') in hostingSuffixes
        val matches = if (shared || label in genericLabels) emptyList() else accounts.filter {
            val issuer = normalize(it.issuer)
            issuer.isNotEmpty() && (issuer == label || label in aliases[issuer].orEmpty() || label in words(it.issuer))
        }
        return (listOfNotNull(remembered) + linked + matches).distinct()
    }

    // As palavras do emissor com 3+ letras ("Portal de Assinaturas Vivo" -> portal, assinaturas, vivo): emissor com nome
    // de produto casa pela marca. Só o rótulo do domínio registrável entra, nunca um subdomínio (de graça para golpista).
    private fun words(issuer: String) = issuer.split(' ', '-', '_', '.', '/').map(::normalize).filter { it.length >= 3 && it !in genericLabels }

    // Minúsculas, sem acentos, espaços e pontuação. (Sem java.text.Normalizer: isto é commonMain.)
    private fun normalize(s: String) = buildString {
        for (c in s.lowercase()) {
            val i = ACCENTED.indexOf(c)
            val n = if (i >= 0) PLAIN[i] else c
            if (n.isLetterOrDigit()) append(n)
        }
    }
}
