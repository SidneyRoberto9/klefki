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

    private suspend fun accounts(source: ImportSource) = read(source).getOrThrow().accounts

    private fun ParsedAccount.secret() = Base32.encode(params.secret)

    @Test
    fun aegisPlainSkipsNonTotpAndBadEntries() = runTest {
        val json = """{"version":1,"header":{},"db":{"version":2,"entries":[
          {"type":"totp","name":"alice","issuer":"Acme","info":{"secret":"JBSWY3DPEHPK3PXP","algo":"SHA256","digits":8,"period":60}},
          {"type":"totp","name":"bob","issuer":"Beta","info":{"secret":"JBSWY3DPEHPK3PXP"}},
          {"type":"hotp","name":"h","issuer":"H","info":{"secret":"JBSWY3DPEHPK3PXP","counter":1}},
          {"type":"steam","name":"s","issuer":"S","info":{"secret":"JBSWY3DPEHPK3PXP"}},
          {"type":"totp","name":"bad","issuer":"X","info":{"secret":"JBSWY3DPEHPK3PXP","digits":11}},
          {"type":"totp","name":"wide","issuer":"W","info":{"secret":"JBSWY3DPEHPK3PXP","digits":7,"period":15}}]}}"""
        val list = accounts(ImportSource.Json(json.encodeToByteArray()))
        assertEquals(3, list.size)
        assertEquals(7, list[2].params.digits)
        assertEquals(15, list[2].params.periodSeconds)
        assertEquals("Acme", list[0].issuer)
        assertEquals("alice", list[0].label)
        assertEquals(HashAlgorithm.SHA256, list[0].params.algorithm)
        assertEquals(8, list[0].params.digits)
        assertEquals(60, list[0].params.periodSeconds)
        assertEquals(HashAlgorithm.SHA1, list[1].params.algorithm)
        assertEquals(30, list[1].params.periodSeconds)
    }

    @Test
    fun aJsonExportThatStartsWithAByteOrderMarkStillImports() = runTest {
        val json = """{"version":1,"header":{},"db":{"version":2,"entries":[
          {"type":"totp","name":"alice","issuer":"Acme","info":{"secret":"JBSWY3DPEHPK3PXP"}}]}}"""
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + json.encodeToByteArray()
        assertEquals(listOf("Acme"), read(ImportSource.Json(bytes)).getOrNull()?.accounts?.map { it.issuer })
    }

    @Test
    fun aegisReportsEveryEntryItCannotImportWithItsReason() = runTest {
        val json = """{"version":1,"header":{},"db":{"version":2,"entries":[
          {"type":"totp","name":"ok","issuer":"Acme","info":{"secret":"JBSWY3DPEHPK3PXP"}},
          {"type":"hotp","name":"h","issuer":"H","info":{"secret":"JBSWY3DPEHPK3PXP","counter":1}},
          {"type":"steam","name":"s","issuer":"S","info":{"secret":"JBSWY3DPEHPK3PXP"}},
          {"type":"totp","name":"eleven","issuer":"X","info":{"secret":"JBSWY3DPEHPK3PXP","digits":11}},
          {"type":"totp","name":"fast","issuer":"Y","info":{"secret":"JBSWY3DPEHPK3PXP","period":10}},
          {"type":"totp","name":"md5","issuer":"Z","info":{"secret":"JBSWY3DPEHPK3PXP","algo":"MD5"}},
          {"type":"totp","name":"nokey","issuer":"W","info":{"secret":"!!"}},
          "lixo"]}}"""
        val report = read(ImportSource.Json(json.encodeToByteArray())).getOrThrow()
        assertEquals(listOf("Acme"), report.accounts.map { it.issuer })
        assertEquals(
            listOf(
                Skipped("H · h", "HOTP não é suportado"),
                Skipped("S · s", "Steam não é suportado"),
                Skipped("X · eleven", "11 dígitos não são suportados"),
                Skipped("Y · fast", "período de 10 s não é suportado"),
                Skipped("Z · md5", "algoritmo MD5 não é suportado"),
                Skipped("W · nokey", "chave secreta inválida"),
                Skipped("Entrada 8", "formato não reconhecido"),
            ),
            report.skipped,
        )
        assertEquals(null, report.batch)
    }

    @Test
    fun aFileWithOnlyUnsupportedEntriesStillShowsWhatWasLeftOut() = runTest {
        val json = """{"db":{"entries":[{"type":"hotp","name":"h","issuer":"H","info":{"secret":"JBSWY3DPEHPK3PXP"}}]}}"""
        val report = read(ImportSource.Json(json.encodeToByteArray())).getOrThrow()
        assertEquals(emptyList(), report.accounts)
        assertEquals(listOf(Skipped("H · h", "HOTP não é suportado")), report.skipped)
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
          {"name":"Counter","secret":"JBSWY3DPEHPK3PXP","otp":{"tokenType":"HOTP"}},
          {"name":"Valve","secret":"JBSWY3DPEHPK3PXP","otp":{"account":"gabe","tokenType":"STEAM"}},
          {"name":"Seven","secret":"JBSWY3DPEHPK3PXP","otp":{"account":"x","digits":7,"period":45}},
          {"name":"Five","secret":"JBSWY3DPEHPK3PXP","otp":{"account":"y","digits":5}},
          {"name":"Slow","secret":"JBSWY3DPEHPK3PXP","otp":{"account":"z","period":121}}],"schemaVersion":4}"""
        val list = accounts(ImportSource.Json(json.encodeToByteArray()))
        assertEquals(3, list.size)
        assertEquals(7, list[2].params.digits)
        assertEquals(45, list[2].params.periodSeconds)
        assertEquals("GH", list[0].issuer)
        assertEquals("alice", list[0].label)
        assertEquals(HashAlgorithm.SHA512, list[0].params.algorithm)
        assertEquals("Bare", list[1].issuer)
        assertEquals(6, list[1].params.digits)
        assertEquals(
            listOf(
                Skipped("Counter", "HOTP não é suportado"),
                Skipped("Valve · gabe", "Steam não é suportado"),
                Skipped("Five · y", "5 dígitos não são suportados"),
                Skipped("Slow · z", "período de 121 s não é suportado"),
            ),
            read(ImportSource.Json(json.encodeToByteArray())).getOrThrow().skipped,
        )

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
    fun otpAuthListSkipsBlankLines() = runTest {
        val a = "otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP&issuer=Acme"
        val b = "otpauth://totp/Beta:bob?secret=JBSWY3DPEHPK3PXP"
        val list = accounts(ImportSource.OtpAuthList("$a\r\n\n  \n$b\n"))
        assertEquals(listOf("Acme", "Beta"), list.map { it.issuer })
        assertIs<ImportError.Empty>(read(ImportSource.OtpAuthList("\n \n")).exceptionOrNull())
    }

    @Test
    fun aPasteWithNoOtpAuthLineAtAllStillFailsOnTheFirstUnreadableLine() = runTest {
        val e = read(ImportSource.OtpAuthList("\n\nlixo\noutra coisa")).exceptionOrNull()
        assertEquals(ImportError.BadLine(3), e)
        assertEquals("Não foi possível ler a linha 3.", e?.message)
    }

    @Test
    fun aRecognizedListWhoseEntriesAreAllUnsupportedStillGivesTheReport() = runTest {
        val report = read(ImportSource.OtpAuthList("otpauth://hotp/H:h?secret=JBSWY3DPEHPK3PXP\nlixo")).getOrThrow()
        assertEquals(emptyList(), report.accounts)
        assertEquals(listOf(Skipped("H · h", "HOTP não é suportado"), Skipped("Linha 2", "formato não reconhecido")), report.skipped)
    }

    @Test
    fun aMixedOtpAuthListImportsTheValidLinesAndReportsTheRest() = runTest {
        val ok = "otpauth://totp/Acme:alice?secret=JBSWY3DPEHPK3PXP&issuer=Acme"
        val hotp = "otpauth://hotp/Beta:bob?secret=JBSWY3DPEHPK3PXP&counter=1"
        val seven = "otpauth://totp/Gama:carol?secret=JBSWY3DPEHPK3PXP&digits=11"
        val fast = "otpauth://totp/Delta%3Adave?secret=JBSWY3DPEHPK3PXP&period=10"
        val report = read(ImportSource.OtpAuthList("$ok\n$hotp\n\n$seven\nlixo\n$fast\notpauth://totp/Eta:x")).getOrThrow()
        assertEquals(listOf("Acme"), report.accounts.map { it.issuer })
        assertEquals(
            listOf(
                Skipped("Beta · bob", "HOTP não é suportado"),
                Skipped("Gama · carol", "11 dígitos não são suportados"),
                Skipped("Linha 5", "formato não reconhecido"),
                Skipped("Delta · dave", "período de 10 s não é suportado"),
                Skipped("Eta · x", "sem chave secreta"),
            ),
            report.skipped,
        )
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
        val report = read(ImportSource.GoogleMigration(uri(payload))).getOrThrow()
        val list = report.accounts
        assertEquals(listOf(Skipped("Counter · c", "HOTP não é suportado")), report.skipped)
        assertEquals(1, list.size)
        assertEquals("Example", list[0].issuer)
        assertEquals("alice@google.com", list[0].label)
        assertEquals("JBSWY3DPEHPK3PXP", list[0].secret())
    }

    @Test
    fun googleMigrationReportsEverythingItCannotImport() = runTest {
        fun entry(secret: ByteArray, name: String, algorithm: Long, digits: Long, type: Long) =
            lenField(1, lenField(1, secret) + lenField(2, name.encodeToByteArray()) + intField(4, algorithm) + intField(5, digits) + intField(6, type))
        val payload = entry(secret, "ok", 1, 1, 2) +
            entry(secret, "md5", 4, 1, 2) +
            entry(secret, "wide", 1, 3, 2) +
            entry(ByteArray(0), "empty", 1, 1, 2) +
            entry(secret, "counter", 1, 1, 1)
        val report = read(ImportSource.GoogleMigration(uri(payload))).getOrThrow()
        assertEquals(listOf("ok"), report.accounts.map { it.label })
        assertEquals(
            listOf(
                Skipped("md5", "algoritmo MD5 não é suportado"),
                Skipped("wide", "essa quantidade de dígitos não é suportada"),
                Skipped("empty", "sem chave secreta"),
                Skipped("counter", "HOTP não é suportado"),
            ),
            report.skipped,
        )
    }

    @Test
    fun googleMigrationReadsTheBatchOneBased() = runTest {
        val first = otp(secret, "Example:alice", "Example", 2) + intField(2, 1) + intField(3, 3) + intField(4, 0) + intField(5, 77)
        assertEquals(Batch(1, 3), read(ImportSource.GoogleMigration(uri(first))).getOrThrow().batch)
        val last = otp(secret, "Example:alice", "Example", 2) + intField(3, 3) + intField(4, 2)
        assertEquals(Batch(3, 3), read(ImportSource.GoogleMigration(uri(last))).getOrThrow().batch)
        val single = otp(secret, "Example:alice", "Example", 2) + intField(3, 1) + intField(4, 0)
        assertEquals(null, read(ImportSource.GoogleMigration(uri(single))).getOrThrow().batch)
        assertEquals(null, read(ImportSource.GoogleMigration(uri(otp(secret, "Example:alice", "Example", 2)))).getOrThrow().batch)
    }

    @Test
    fun googleMigrationAcceptsUrlSafeUnpaddedAndRawUri() = runTest {
        val payload = otp(secret, "Example:alice", "Example", 2)
        val urlSafe = Base64.UrlSafe.encode(payload).trimEnd('=')
        val list = accounts(ImportSource.GoogleMigration("otpauth-migration://offline?data=$urlSafe"))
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
        val list = accounts(ImportSource.KlefkiBackup(bytes, "pw"))
        assertEquals("Acme", list[0].issuer)
        assertEquals("JBSWY3DPEHPK3PXP", list[0].secret())
        assertIs<BackupError.WrongPassword>(read(ImportSource.KlefkiBackup(bytes, "x")).exceptionOrNull())
        val nicknamed = Vault(accounts = listOf(vault.accounts.single().copy(nickname = "Pessoal")))
        val withNick = accounts(ImportSource.KlefkiBackup(BackupFile.write(nicknamed, "pw"), "pw"))
        assertEquals("Pessoal", withNick.single().nickname)
        assertIs<BackupError.NotBackup>(read(ImportSource.KlefkiBackup("{}".encodeToByteArray(), "pw")).exceptionOrNull())
    }

    @Test
    fun importingAKlefkiBackupLeavesItsTrashOut() = runTest {
        val acme = Account("1", "Acme", "alice", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 0L)
        val vault = Vault(accounts = listOf(acme), trash = listOf(acme.copy(id = "2", issuer = "Lixo", trashUpdatedAt = 5L)))
        assertEquals(listOf("Acme"), accounts(ImportSource.KlefkiBackup(BackupFile.write(vault, "pw"), "pw")).map { it.issuer })
    }

    @Test
    fun klefkiBackupSkipsAccountsWithUnusableSecret() = runTest {
        val vault = Vault(
            accounts = listOf(
                Account("1", "Acme", "alice", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 0L),
                Account("2", "Bad", "empty", null, "", HashAlgorithm.SHA1, 6, 30, null, 0L),
            ),
        )
        val report = read(ImportSource.KlefkiBackup(BackupFile.write(vault, "pw"), "pw")).getOrThrow()
        assertEquals(listOf("Acme"), report.accounts.map { it.issuer })
        assertEquals(listOf(Skipped("Bad · empty", "chave secreta inválida")), report.skipped)
    }
}
