package dev.sid.klefki.otpauth

import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OtpAuthUriTest {
    private val s = "JBSWY3DPEHPK3PXP"
    private val secret = Base32.decode(s)

    private fun ok(uri: String) = OtpAuthUri.parse(uri).getOrThrow()
    private fun err(uri: String) = OtpAuthUri.parse(uri).exceptionOrNull()

    @Test
    fun issuerParamAndLabelPrefix() {
        val a = ok("otpauth://totp/GitHub:sid?secret=$s&issuer=GitHub")
        assertEquals(ParsedAccount("GitHub", "sid", TotpParams(secret)), a)
    }

    @Test
    fun customParamsAndEncodedLabel() {
        val a = ok("otpauth://totp/sid%40proton.me?secret=$s&issuer=Proton&algorithm=SHA256&digits=8&period=60")
        assertEquals(ParsedAccount("Proton", "sid@proton.me", TotpParams(secret, HashAlgorithm.SHA256, 8, 60)), a)
    }

    @Test
    fun issuerOnlyInLabel() {
        val a = ok("otpauth://totp/AWS:root?secret=$s")
        assertEquals("AWS", a.issuer)
        assertEquals("root", a.label)
    }

    @Test
    fun plusAndPercent20InLabel() {
        val a = ok("otpauth://totp/My%20Bank:Jo+Silva?secret=$s")
        assertEquals("My Bank", a.issuer)
        assertEquals("Jo Silva", a.label)
    }

    @Test
    fun issuerParamWinsOverPrefix() {
        val a = ok("otpauth://totp/Old:sid?secret=$s&issuer=New")
        assertEquals(ParsedAccount("New", "sid", TotpParams(secret)), a)
    }

    @Test
    fun errors() {
        assertIs<OtpAuthError.Hotp>(err("otpauth://hotp/x?secret=$s"))
        assertIs<OtpAuthError.MissingSecret>(err("otpauth://totp/x"))
        assertIs<OtpAuthError.BadSecret>(err("otpauth://totp/x?secret=!!!"))
        assertEquals("digits", (err("otpauth://totp/x?secret=$s&digits=7") as OtpAuthError.BadParameter).name)
        assertEquals("period", (err("otpauth://totp/x?secret=$s&period=45") as OtpAuthError.BadParameter).name)
        assertEquals("algorithm", (err("otpauth://totp/x?secret=$s&algorithm=MD5") as OtpAuthError.BadParameter).name)
        assertIs<OtpAuthError.NotOtpAuth>(err("https://x"))
    }

    @Test
    fun roundTrip() {
        listOf(
            ParsedAccount("GitHub", "sid", TotpParams(secret)),
            ParsedAccount("My Bank", "Jo Silva+x@a.com", TotpParams(secret, HashAlgorithm.SHA512, 8, 60)),
            ParsedAccount("A:B", "çã/é", TotpParams(secret)),
            ParsedAccount("", "solo", TotpParams(secret)),
        ).forEach {
            val uri = OtpAuthUri.format(it)
            assertTrue('+' !in uri.substringBefore('?'), uri)
            assertEquals(it, ok(uri), uri)
        }
    }
}
