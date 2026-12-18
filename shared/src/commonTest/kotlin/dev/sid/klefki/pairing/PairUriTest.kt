package dev.sid.klefki.pairing

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals

class PairUriTest {
    private val key = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(byteArrayOf(4) + ByteArray(64))

    private fun uri(name: String) =
        "klefki://pair?v=1&r=https%3A%2F%2Frelay.example&c=${"A".repeat(22)}&k=$key&n=$name"

    @Test
    fun theComputerNameIsCappedAt64CharactersWithoutControlCharacters() {
        val name = PairUri.parse(uri("a".repeat(100))).getOrThrow().name
        assertEquals(64, name.length)
        assertEquals("ab", PairUri.parse(uri("a%00%0Ab")).getOrThrow().name)
    }
}
