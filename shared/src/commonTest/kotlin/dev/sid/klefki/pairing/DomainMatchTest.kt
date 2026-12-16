package dev.sid.klefki.pairing

import dev.sid.klefki.model.Account
import dev.sid.klefki.totp.HashAlgorithm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DomainMatchTest {
    private fun account(id: String, issuer: String, label: String = "x") =
        Account(id, issuer, label, null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 0)

    private val github = account("1", "GitHub", "sid")
    private val googleA = account("2", "Google", "a")
    private val googleB = account("3", "Google", "b")
    private val aws = account("4", "AWS")
    private val all = listOf(github, googleA, googleB, aws)

    private fun ids(origin: String, choices: Map<String, String> = emptyMap()) =
        DomainMatch.candidates("c1", origin, all, choices.mapKeys { DomainMatch.choiceKey("c1", it.key) }).map { it.id }

    @Test
    fun registrableDomain() {
        assertEquals("google.com", DomainMatch.registrableDomain("https://accounts.google.com"))
        assertEquals("itau.com.br", DomainMatch.registrableDomain("https://login.itau.com.br"))
        assertEquals("localhost", DomainMatch.registrableDomain("http://localhost:8000"))
        assertEquals("github.com", DomainMatch.registrableDomain("https://GitHub.com:443/path?q=1"))
        assertEquals("10.0.0.1", DomainMatch.registrableDomain("http://10.0.0.1:3000"))
        assertNull(DomainMatch.registrableDomain("null"))
        assertNull(DomainMatch.registrableDomain(""))
    }

    @Test
    fun candidatesByIssuerLabel() {
        assertEquals(listOf("1"), ids("https://github.com"))
        assertEquals(listOf("2", "3"), ids("https://accounts.google.com"))
        assertEquals(listOf("4"), ids("https://signin.aws.amazon.com"))
        assertEquals(emptyList(), ids("https://example.org"))
    }

    @Test
    fun rememberedChoiceComesFirstOnlyWhenTheAccountStillExists() {
        val origin = "https://accounts.google.com"
        assertEquals(listOf("3", "2"), ids(origin, mapOf(origin to "3")))
        assertEquals(listOf("2", "3"), ids(origin, mapOf(origin to "gone")))
    }

    @Test
    fun rememberedChoiceIsKeyedByTheExactOrigin() {
        val github = mapOf("https://github.com" to "4")
        assertEquals(listOf("4", "1"), ids("https://github.com", github))
        assertEquals(listOf("1"), ids("https://github.com:8443", github), "outra porta")
        assertEquals(listOf("1"), ids("http://github.com", github), "outro esquema")
        assertEquals(listOf("1"), ids("https://gist.github.com", github), "outro subdomínio")
        assertEquals(emptyList(), ids("https://evil.fly.dev", mapOf("https://my-app.fly.dev" to "4")))
    }

    @Test
    fun aRememberedAccountThatIsNotAnIssuerMatchIsTheOnlyCandidate() {
        assertEquals(listOf("4"), ids("https://intranet.example.org", mapOf("https://intranet.example.org" to "4")))
    }

    @Test
    fun normalizationAndAliases() {
        val accents = account("5", "Itaú Unibanco")
        val ms = account("6", "Microsoft")
        val x = account("7", "X")
        val list = listOf(accents, ms, x)
        assertEquals(listOf("5"), DomainMatch.candidates("c1", "https://itauunibanco.com.br", list, emptyMap()).map { it.id })
        assertEquals(listOf("6"), DomainMatch.candidates("c1", "https://login.live.com", list, emptyMap()).map { it.id })
        assertEquals(listOf("6"), DomainMatch.candidates("c1", "https://outlook.com", list, emptyMap()).map { it.id })
        assertEquals(listOf("7"), DomainMatch.candidates("c1", "https://twitter.com", list, emptyMap()).map { it.id })
        assertEquals(listOf("2", "3"), DomainMatch.candidates("c1", "https://youtube.com", all, emptyMap()).map { it.id })
    }

    @Test
    fun anIssuerWordMatchesTheSiteLabel() {
        val vivo = account("8", "Portal de Assinaturas Vivo")
        val itau = account("9", "Itaú Unibanco")
        val myBank = account("10", "My Bank")
        val list = listOf(vivo, itau, myBank, github)
        fun ids(origin: String) = DomainMatch.candidates("c1", origin, list, emptyMap()).map { it.id }
        assertEquals(listOf("8"), ids("https://portaldeassinaturas.vivo.com.br"))
        assertEquals(listOf("9"), ids("https://www.itau.com.br"))
        assertEquals(emptyList(), ids("https://my.com"), "palavra curta demais")
        assertEquals(emptyList(), ids("https://github.evil.com"), "subdomínio nunca casa")
    }
}
