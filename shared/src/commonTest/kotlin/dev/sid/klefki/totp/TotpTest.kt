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
    fun secondsLeft() {
        assertEquals(1, Totp.secondsLeft(params(HashAlgorithm.SHA1), 59))
        assertEquals(30, Totp.secondsLeft(params(HashAlgorithm.SHA1), 60))
    }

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

    @Test
    fun secondsLeftAtPeriodEdges() {
        val p30 = params(HashAlgorithm.SHA1)
        assertEquals(30, Totp.secondsLeft(p30, 0))
        assertEquals(1, Totp.secondsLeft(p30, 29))
        assertEquals(30, Totp.secondsLeft(p30, 30))
        val p60 = TotpParams(secrets.getValue(HashAlgorithm.SHA1).encodeToByteArray(), periodSeconds = 60)
        assertEquals(60, Totp.secondsLeft(p60, 60))
        assertEquals(1, Totp.secondsLeft(p60, 119))
        assertEquals(31, Totp.secondsLeft(p60, 89))
    }
}
