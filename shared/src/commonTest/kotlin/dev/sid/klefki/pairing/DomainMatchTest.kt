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
        DomainMatch.candidates(origin, all, choices).map { it.id }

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
    fun rememberedChoiceWinsOnlyWhenTheAccountStillExists() {
        assertEquals(listOf("3"), ids("https://accounts.google.com", mapOf("google.com" to "3")))
        assertEquals(listOf("2", "3"), ids("https://accounts.google.com", mapOf("google.com" to "gone")))
    }

    @Test
    fun normalizationAndAliases() {
        val accents = account("5", "Itaú Unibanco")
        val ms = account("6", "Microsoft")
        val x = account("7", "X")
        val list = listOf(accents, ms, x)
        assertEquals(listOf("5"), DomainMatch.candidates("https://itauunibanco.com.br", list, emptyMap()).map { it.id })
        assertEquals(listOf("6"), DomainMatch.candidates("https://login.live.com", list, emptyMap()).map { it.id })
        assertEquals(listOf("6"), DomainMatch.candidates("https://outlook.com", list, emptyMap()).map { it.id })
        assertEquals(listOf("7"), DomainMatch.candidates("https://twitter.com", list, emptyMap()).map { it.id })
        assertEquals(listOf("2", "3"), DomainMatch.candidates("https://youtube.com", all, emptyMap()).map { it.id })
    }
}
