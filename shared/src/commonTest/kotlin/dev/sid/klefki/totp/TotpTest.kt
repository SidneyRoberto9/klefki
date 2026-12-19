package dev.sid.klefki.totp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TotpTest {
    private val secrets = mapOf(
        HashAlgorithm.SHA1 to "12345678901234567890",
        HashAlgorithm.SHA256 to "12345678901234567890123456789012",
        HashAlgorithm.SHA512 to "1234567890123456789012345678901234567890123456789012345678901234",
    )

    private val vectors = listOf(
        59L to listOf("94287082", "46119246", "90693936"),
        1111111109L to listOf("07081804", "68084774", "25091201"),
        1111111111L to listOf("14050471", "67062674", "99943326"),
        1234567890L to listOf("89005924", "91819424", "93441116"),
        2000000000L to listOf("69279037", "90698825", "38618901"),
        20000000000L to listOf("65353130", "77737706", "47863826"),
    )

    private fun params(a: HashAlgorithm, digits: Int = 8) =
        TotpParams(secrets.getValue(a).encodeToByteArray(), a, digits)

    @Test
    fun rfc6238Vectors() {
        for ((epoch, expected) in vectors) {
            HashAlgorithm.entries.forEachIndexed { i, a ->
                assertEquals(expected[i], Totp.code(params(a), epoch), "$a @ $epoch")
            }
        }
    }

    @Test
    fun sixDigitsTruncates() = assertEquals("287082", Totp.code(params(HashAlgorithm.SHA1, 6), 59))

    @Test
    fun paramsEqualByContent() =
        assertEquals(params(HashAlgorithm.SHA1), params(HashAlgorithm.SHA1))

    @Test
    fun emptySecretIsRejected() {
        assertFailsWith<IllegalArgumentException> { TotpParams(ByteArray(0)) }
    }

    // RFC 4226 Appendix D: HOTP com o segredo ASCII "12345678901234567890"; contador n equivale a epoch n * 30 com período 30.
    private val hotp = listOf(
        "755224", "287082", "359152", "969429", "338314", "254676", "287922", "162583", "399871", "520489",
    )

    @Test
    fun rfc4226AppendixDCounters0To9() {
        hotp.forEachIndexed { counter, expected ->
            assertEquals(expected, Totp.code(params(HashAlgorithm.SHA1, 6), counter * 30L), "counter $counter")
            assertEquals(expected, Totp.code(params(HashAlgorithm.SHA1, 6), counter * 30L + 29), "counter $counter end")
        }
    }

    @Test
    fun counterAboveUint32DoesNotTruncate() {
        val p = params(HashAlgorithm.SHA1, 6)
        assertEquals("999456", Totp.code(p, (1L shl 32) * 30))
        assertEquals("108930", Totp.code(p, ((1L shl 32) + 1) * 30))
        assertEquals("445672", Totp.code(p, (1L shl 40) * 30))
        assertEquals("55999456", Totp.code(params(HashAlgorithm.SHA1, 8), (1L shl 32) * 30))
    }

    @Test
    fun codeChangesExactlyAtThePeriodEdge() {
        val p = params(HashAlgorithm.SHA1, 6)
        assertEquals(Totp.code(p, 0), Totp.code(p, 29))
        assertEquals(Totp.code(p, 30), Totp.code(p, 59))
        assertEquals("755224", Totp.code(p, 29))
        assertEquals("287082", Totp.code(p, 30))
    }

    // Fora do RFC 6238 (dígitos 7, 9 e 10; períodos 15 e 45 s), com os segredos do Apêndice B. Esperados calculados à
    // parte com node:crypto (HMAC do contador floor(t / período), truncamento dinâmico, módulo 10^dígitos).
    private val wider = listOf(
        Triple(7, 30, listOf(59L to listOf("4287082", "6119246", "0693936"), 2000000000L to listOf("9279037", "0698825", "8618901"))),
        Triple(9, 30, listOf(59L to listOf("094287082", "746119246", "490693936"), 20000000000L to listOf("465353130", "777737706", "047863826"))),
        Triple(10, 30, listOf(59L to listOf("1094287082", "0746119246", "0490693936"), 2000000000L to listOf("2069279037", "1790698825", "1938618901"))),
        Triple(6, 15, listOf(59L to listOf("969429", "975832", "628588"), 1111111109L to listOf("199842", "878183", "411029"))),
        Triple(8, 15, listOf(1234567890L to listOf("45646852", "32822685", "45563764"))),
        Triple(6, 45, listOf(1111111111L to listOf("581063", "248663", "727735"), 20000000000L to listOf("539061", "240088", "406746"))),
        Triple(8, 45, listOf(1111111109L to listOf("05974356", "73856651", "45278384"))),
        Triple(6, 120, listOf(1111111109L to listOf("177258", "679873", "437428"))),
    )

    @Test
    fun widerDigitsAndPeriodsMatchIndependentVectors() {
        for ((digits, period, cases) in wider) {
            for ((epoch, expected) in cases) {
                HashAlgorithm.entries.forEachIndexed { i, a ->
                    val p = TotpParams(secrets.getValue(a).encodeToByteArray(), a, digits, period)
                    assertEquals(expected[i], Totp.code(p, epoch), "$a $digits dígitos $period s @ $epoch")
                }
            }
        }
    }

    @Test
    fun digitsFrom6To10AndPeriodsFrom15To120AreTheAcceptedRange() {
        val s = byteArrayOf(1)
        (6..10).forEach { TotpParams(s, digits = it) }
        (15..120).forEach { TotpParams(s, periodSeconds = it) }
        listOf(0, 5, 11).forEach { assertFailsWith<IllegalArgumentException>("$it dígitos") { TotpParams(s, digits = it) } }
        listOf(0, 14, 121).forEach { assertFailsWith<IllegalArgumentException>("$it s") { TotpParams(s, periodSeconds = it) } }
    }
}
