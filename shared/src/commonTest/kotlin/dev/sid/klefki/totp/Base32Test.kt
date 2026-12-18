package dev.sid.klefki.totp

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class Base32Test {
    private val foobar = "foobar".encodeToByteArray()

    @Test
    fun encodesWithoutPadding() = assertEquals("MZXW6YTBOI", Base32.encode(foobar))

    @Test
    fun decodeIgnoresSpacesHyphensAndCase() = assertContentEquals(foobar, Base32.decode("mzxw 6ytb-oi"))

    @Test
    fun decodeAcceptsPadding() = assertContentEquals(foobar, Base32.decode("MZXW6YTBOI======"))

    @Test
    fun decodeRejectsInvalidCharacter() {
        assertFailsWith<IllegalArgumentException> { Base32.decode("MZXW1") }
    }

    @Test
    fun decodeToleratesPastedWhitespaceAndRejectsNonAsciiLetters() {
        assertContentEquals(Base32.decode("JBSWY3DPEHPK3PXP"), Base32.decode("jbsw y3dp\tehpk\n3pxp\u00A0"))
        assertFailsWith<IllegalArgumentException> { Base32.decode("MZXWß") }
    }

    @Test
    fun decodeDropsZeroWidthCharacters() =
        assertContentEquals(foobar, Base32.decode("MZXW\u200B6Y\u200CTB\u200DOI\uFEFF"))

    @Test
    fun dotlessIAndLongSAreNotFoldedIntoLetters() {
        assertFailsWith<IllegalArgumentException> { Base32.decode("MZXW6YTBı") }
        assertFailsWith<IllegalArgumentException> { Base32.decode("MZXW6YTBſ") }
    }
}
