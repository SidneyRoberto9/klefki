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

    private val portal = "https://portaldeassinaturas.vivo.com.br"

    @Test
    fun aLinkedAccountIsACandidateEvenWithAnUnrelatedIssuer() {
        val linked = account("9", "Minha Empresa").copy(sites = listOf(portal))
        assertEquals(listOf(linked), DomainMatch.candidates("c1", portal, all + linked, emptyMap()))
    }

    @Test
    fun candidatesComeRememberedThenLinkedThenByName() {
        val g1 = account("g1", "Google")
        val g2 = account("g2", "Google").copy(sites = listOf("https://accounts.google.com"))
        val x = account("x", "Outro").copy(sites = listOf("https://accounts.google.com"))
        val g3 = account("g3", "Google")
        val choices = mapOf(DomainMatch.choiceKey("c1", "https://accounts.google.com") to "g1")
        val got = DomainMatch.candidates("c1", "https://accounts.google.com", listOf(g3, g1, x, g2), choices)
        assertEquals(listOf("g1", "x", "g2", "g3"), got.map { it.id })
    }

    @Test
    fun aLinkMatchesOnlyTheExactOrigin() {
        val linked = account("9", "Minha Empresa").copy(sites = listOf("https://a.com"))
        assertEquals(emptyList(), DomainMatch.candidates("c1", "https://a.com:8443", listOf(linked), emptyMap()))
        assertEquals(emptyList(), DomainMatch.candidates("c1", "http://a.com", listOf(linked), emptyMap()))
    }

    @Test
    fun sharedSuffixesAndHostingProvidersYieldNoSuggestion() {
        val booking = account("11", "Booking.com")
        val gh = account("12", "GitHub")
        val list = listOf(booking, gh)
        fun ids(origin: String) = DomainMatch.candidates("c1", origin, list, emptyMap()).map { it.id }
        assertEquals(emptyList(), ids("https://x.com.tr"))
        assertEquals(emptyList(), ids("https://evil.github.io"))
        assertEquals(emptyList(), ids("https://github.github.io"))
        assertEquals(listOf("11"), ids("https://booking.com"))
        assertEquals("x.com.tr", DomainMatch.registrableDomain("https://www.x.com.tr"))
    }

    @Test
    fun genericLabelsNeverMatch() {
        val login = account("13", "Login")
        val app = account("14", "App Secure")
        val list = listOf(login, app)
        listOf("https://login.com", "https://app.io", "https://secure.net", "https://www.com").forEach {
            assertEquals(emptyList(), DomainMatch.candidates("c1", it, list, emptyMap()).map { a -> a.id }, it)
        }
    }
}
