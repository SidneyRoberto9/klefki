package dev.sid.klefki.cloud

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RecoveryCodeTest {
    private val root = ByteArray(32) { (it * 7 + 3).toByte() }

    @Test
    fun encodeThenDecodeRoundTrips() {
        val words = RecoveryCode.encode(root)
        assertEquals(24, words.size)
        assertContentEquals(root, RecoveryCode.decode(words))
    }

    @Test
    fun aSwappedWordFailsTheChecksum() {
        val words = RecoveryCode.encode(root).toMutableList()
        words[0] = BIP39_WORDS.first { it != words[0] }
        assertFailsWith<RecoveryCodeError.Checksum> { RecoveryCode.decode(words) }
    }

    @Test
    fun twentyThreeWordsIsWrongCount() {
        val e = assertFailsWith<RecoveryCodeError.WrongCount> { RecoveryCode.decode(RecoveryCode.encode(root).drop(1)) }
        assertEquals("O código tem 24 palavras; você digitou 23.", e.message)
    }

    @Test
    fun anUnknownWordNamesItsPosition() {
        val words = RecoveryCode.encode(root).toMutableList()
        words[6] = "xyz"
        val e = assertFailsWith<RecoveryCodeError.UnknownWord> { RecoveryCode.decode(words) }
        assertEquals("A palavra 7 (\"xyz\") não está na lista.", e.message)
    }

    @Test
    fun parseIgnoresCaseAccentsAndExtraSpaces() {
        assertEquals(listOf("abacate", "acao", "coracao"), RecoveryCode.parse("  ABACATE \n\tAção   Coração\r\n"))
        assertEquals(emptyList(), RecoveryCode.parse("   "))
    }
}
