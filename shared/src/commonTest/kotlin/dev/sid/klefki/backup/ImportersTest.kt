package dev.sid.klefki.backup

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Vault
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ImportersTest {
    private suspend fun read(source: ImportSource) = Importers.read(source)

    private fun ParsedAccount.secret() = Base32.encode(params.secret)

    @Test
    fun aegisPlainSkipsNonTotpAndBadEntries() = runTest {
        val json = """{"version":1,"header":{},"db":{"version":2,"entries":[
          {"type":"totp","name":"alice","issuer":"Acme","info":{"secret":"JBSWY3DPEHPK3PXP","algo":"SHA256","digits":8,"period":60}},
          {"type":"totp","name":"bob","issuer":"Beta","info":{"secret":"JBSWY3DPEHPK3PXP"}},
          {"type":"hotp","name":"h","issuer":"H","info":{"secret":"JBSWY3DPEHPK3PXP","counter":1}},
          {"type":"steam","name":"s","issuer":"S","info":{"secret":"JBSWY3DPEHPK3PXP"}},
          {"type":"totp","name":"bad","issuer":"X","info":{"secret":"JBSWY3DPEHPK3PXP","digits":7}}]}}"""
        val list = read(ImportSource.Json(json.encodeToByteArray())).getOrThrow()
        assertEquals(2, list.size)
        assertEquals("Acme", list[0].issuer)
        assertEquals("alice", list[0].label)
        assertEquals(HashAlgorithm.SHA256, list[0].params.algorithm)
        assertEquals(8, list[0].params.digits)
        assertEquals(60, list[0].params.periodSeconds)
        assertEquals(HashAlgorithm.SHA1, list[1].params.algorithm)
        assertEquals(30, list[1].params.periodSeconds)
    }

    @Test
    fun aegisEncryptedFails() = runTest {
        val e = read(ImportSource.Json("""{"version":1,"header":{},"db":"AAAA=="}""".encodeToByteArray())).exceptionOrNull()
        assertIs<ImportError.EncryptedAegis>(e)
        assertEquals("Exporte do Aegis sem senha e tente de novo.", e.message)
    }

    @Test
    fun twoFasPlainAndEncrypted() = runTest {
        val json = """{"services":[
          {"name":"GitHub","secret":"JBSWY3DPEHPK3PXP","otp":{"account":"alice","issuer":"GH","digits":8,"period":60,"algorithm":"SHA512","tokenType":"TOTP"}},
          {"name":"Bare","secret":"JBSWY3DPEHPK3PXP","otp":{"account":"bob"}},
          {"name":"Counter","secret":"JBSWY3DPEHPK3PXP","otp":{"tokenType":"HOTP"}}],"schemaVersion":4}"""
        val list = read(ImportSource.Json(json.encodeToByteArray())).getOrThrow()
        assertEquals(2, list.size)
        assertEquals("GH", list[0].issuer)
        assertEquals("alice", list[0].label)
        assertEquals(HashAlgorithm.SHA512, list[0].params.algorithm)
        assertEquals("Bare", list[1].issuer)
        assertEquals(6, list[1].params.digits)

        val enc = read(ImportSource.Json("""{"services":[],"servicesEncrypted":"abc:def:ghi"}""".encodeToByteArray())).exceptionOrNull()
        assertIs<ImportError.Encrypted2fas>(enc)
    }

    @Test
    fun unknownJsonAndEmpty() = runTest {
        assertIs<ImportError.UnknownJson>(read(ImportSource.Json("""{"x":1}""".encodeToByteArray())).exceptionOrNull())
        assertIs<ImportError.UnknownJson>(read(ImportSource.Json("nope".encodeToByteArray())).exceptionOrNull())
        assertIs<ImportError.Empty>(read(ImportSource.Json("""{"services":[]}""".encodeToByteArray())).exceptionOrNull())
    }

    @Test
    fun otpAuthListSkipsBlankLinesAndReportsLineNumber() = runTest {
        val a = "otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP&issuer=Acme"
        val b = "otpauth://totp/Beta:bob?secret=JBSWY3DPEHPK3PXP"
        val list = read(ImportSource.OtpAuthList("$a\r\n\n  \n$b\n")).getOrThrow()
        assertEquals(listOf("Acme", "Beta"), list.map { it.issuer })
        val e = read(ImportSource.OtpAuthList("$a\n\nlixo\n$b")).exceptionOrNull()
        assertEquals(ImportError.BadLine(3), e)
        assertEquals("Não foi possível ler a linha 3.", e?.message)
        assertIs<ImportError.Empty>(read(ImportSource.OtpAuthList("\n \n")).exceptionOrNull())
    }

    @Test
    fun otpAuthListSkipsHotpLines() = runTest {
        val totp = "otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP"
        val hotp = "otpauth://hotp/Beta:bob?secret=JBSWY3DPEHPK3PXP&counter=1"
        assertEquals(1, read(ImportSource.OtpAuthList("$totp\n$hotp")).getOrThrow().size)
    }

    private fun varint(n: Long): ByteArray {
        val out = ArrayList<Byte>()
        var v = n
        while (v >= 0x80) {
            out.add(((v and 0x7F) or 0x80).toByte())
            v = v shr 7
        }
        out.add(v.toByte())
        return out.toByteArray()
    }

    private fun lenField(field: Int, data: ByteArray) = varint((field shl 3 or 2).toLong()) + varint(data.size.toLong()) + data
    private fun intField(field: Int, v: Long) = varint((field shl 3).toLong()) + varint(v)

    private fun otp(secret: ByteArray, name: String, issuer: String, type: Long) =
        lenField(1, lenField(1, secret) + lenField(2, name.encodeToByteArray()) + lenField(3, issuer.encodeToByteArray()) +
            intField(4, 1) + intField(5, 1) + intField(6, type))

    private fun uri(payload: ByteArray, encode: (String) -> String = { it }): String {
        val b64 = Base64.encode(payload)
        return "otpauth-migration://offline?data=" + encode(b64).replace("+", "%2B").replace("/", "%2F").replace("=", "%3D")
    }

    private val secret = "Hello!".encodeToByteArray() + byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte())

    @Test
    fun googleMigrationKeepsTotpIgnoresHotp() = runTest {
        val payload = otp(secret, "Example:alice@google.com", "Example", 2) +
            otp(secret, "Counter:c", "Counter", 1) + intField(2, 1) + intField(3, 1) + lenField(9, byteArrayOf(1, 2))
        val list = read(ImportSource.GoogleMigration(uri(payload))).getOrThrow()
        assertEquals(1, list.size)
        assertEquals("Example", list[0].issuer)
        assertEquals("alice@google.com", list[0].label)
        assertEquals("JBSWY3DPEHPK3PXP", list[0].secret())
    }

    @Test
    fun googleMigrationAcceptsUrlSafeUnpaddedAndRawUri() = runTest {
        val payload = otp(secret, "Example:alice", "Example", 2)
        val urlSafe = Base64.UrlSafe.encode(payload).trimEnd('=')
        val list = read(ImportSource.GoogleMigration("otpauth-migration://offline?data=$urlSafe")).getOrThrow()
        assertEquals("alice", list[0].label)
        assertIs<ImportError.BadMigration>(read(ImportSource.GoogleMigration("otpauth-migration://offline?data=@@@")).exceptionOrNull())
        assertIs<ImportError.BadMigration>(read(ImportSource.GoogleMigration("otpauth://totp/x?secret=AA")).exceptionOrNull())
        val truncated = Base64.encode(payload.copyOf(payload.size - 3))
        assertIs<ImportError.BadMigration>(read(ImportSource.GoogleMigration("otpauth-migration://offline?data=$truncated")).exceptionOrNull())
    }

    @Test
    fun klefkiBackupMapsAccountsAndPropagatesErrors() = runTest {
        val vault = Vault(accounts = listOf(Account("1", "Acme", "alice", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 0L)))
        val bytes = BackupFile.write(vault, "pw")
        val list = read(ImportSource.KlefkiBackup(bytes, "pw")).getOrThrow()
        assertEquals("Acme", list[0].issuer)
        assertEquals("JBSWY3DPEHPK3PXP", list[0].secret())
        assertIs<BackupError.WrongPassword>(read(ImportSource.KlefkiBackup(bytes, "x")).exceptionOrNull())
        val nicknamed = Vault(accounts = listOf(vault.accounts.single().copy(nickname = "Pessoal")))
        val withNick = read(ImportSource.KlefkiBackup(BackupFile.write(nicknamed, "pw"), "pw")).getOrThrow()
        assertEquals("Pessoal", withNick.single().nickname)
        assertIs<BackupError.NotBackup>(read(ImportSource.KlefkiBackup("{}".encodeToByteArray(), "pw")).exceptionOrNull())
    }

    @Test
    fun klefkiBackupSkipsAccountsWithUnusableSecret() = runTest {
        val vault = Vault(
            accounts = listOf(
                Account("1", "Acme", "alice", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 0L),
                Account("2", "Bad", "empty", null, "", HashAlgorithm.SHA1, 6, 30, null, 0L),
            ),
        )
        val list = read(ImportSource.KlefkiBackup(BackupFile.write(vault, "pw"), "pw")).getOrThrow()
        assertEquals(listOf("Acme"), list.map { it.issuer })
    }
}
