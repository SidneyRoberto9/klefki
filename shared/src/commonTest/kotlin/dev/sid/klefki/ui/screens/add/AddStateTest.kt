package dev.sid.klefki.ui.screens.add

import dev.sid.klefki.otpauth.OtpAuthUri
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.QrImageResult
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.vault.AddResult
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private const val GITHUB = "otpauth://totp/GitHub:sidneyroberto9?secret=JBSWY3DPEHPK3PXP&issuer=GitHub"
private const val INVALID_QR = "Este QR não é de uma conta 2FA. Use o QR da verificação em duas etapas."

// Uma conta TOTP no formato de exportação do Google Authenticator: otp_parameters { secret 1..5, name "a", issuer "B", SHA1, 6 dígitos, TOTP }.
private val MIGRATION = "otpauth-migration://offline?data=" +
    Base64.encode(byteArrayOf(0x0A, 0x13, 0x0A, 0x05, 1, 2, 3, 4, 5, 0x12, 0x01, 0x61, 0x1A, 0x01, 0x42, 0x20, 0x01, 0x28, 0x01, 0x30, 0x02))
        .replace("+", "%2B").replace("/", "%2F").replace("=", "%3D")

class AddStateTest {
    private class Setup(val repo: VaultRepository, val add: AddState)

    private suspend fun setup(): Setup {
        val repo = VaultRepository(FakePlatform().secureStore) { 12L }
        repo.load()
        return Setup(repo, AddState(repo))
    }

    private fun parsed() = requireNotNull(OtpAuthUri.parse(GITHUB).getOrNull())

    @Test
    fun aQrThatIsNotAnOtpauthLinkIsInvalid() = runTest {
        val r = setup().add.onScan("https://example.com/login")
        assertEquals(ScanResult.Invalid(INVALID_QR), r)
    }

    @Test
    fun garbagePayloadsAreInvalidAndNeverCrash() = runTest {
        val add = setup().add
        listOf("", "   ", "otpauth://totp/", "otpauth://totp/?secret=", "otpauth-migration://x", "otpauth-migration://offline?data=@@@").forEach {
            assertIs<ScanResult.Invalid>(add.onScan(it), "payload: \"$it\"")
        }
    }

    @Test
    fun anAccountWithoutIssuerOrLabelIsNamedContaSemNome() {
        val p = requireNotNull(OtpAuthUri.parse("otpauth://totp/?secret=JBSWY3DPEHPK3PXP").getOrNull())
        assertEquals("Conta sem nome", p.displayName)
        assertEquals("GitHub", parsed().displayName)
        assertEquals("sid", ParsedAccount("", "sid", parsed().params).displayName)
    }

    @Test
    fun aHotpQrExplainsItIsNotSupported() = runTest {
        val r = setup().add.onScan("otpauth://hotp/Beta:bob?secret=JBSWY3DPEHPK3PXP&counter=1")
        assertEquals(ScanResult.Invalid("Não foi possível usar contas HOTP."), r)
    }

    @Test
    fun anUnsupportedParameterIsNamedInTheMessage() = runTest {
        val add = setup().add
        listOf("digits=11" to "dígitos", "period=10" to "período", "algorithm=MD5" to "algoritmo").forEach { (q, name) ->
            val r = add.onScan("otpauth://totp/Beta:bob?secret=JBSWY3DPEHPK3PXP&$q")
            assertEquals(ScanResult.Invalid("Não foi possível usar o parâmetro $name."), r)
        }
    }

    @Test
    fun aValidOtpauthQrIsFound() = runTest {
        val r = setup().add.onScan(GITHUB)
        val found = assertIs<ScanResult.Found>(r)
        assertEquals("GitHub", found.account.issuer)
        assertEquals("sidneyroberto9", found.account.label)
    }

    @Test
    fun aQrOfASavedAccountIsADuplicateOfIt() = runTest {
        val s = setup()
        s.repo.add(parsed())
        val r = assertIs<ScanResult.Duplicate>(s.add.onScan(GITHUB))
        assertEquals(s.repo.vault.value.accounts.single(), r.existing)
    }

    @Test
    fun aGoogleExportQrCarriesItsAccountsToTheImport() = runTest {
        val r = assertIs<ScanResult.Migration>(setup().add.onScan(MIGRATION))
        assertEquals(listOf("B"), r.report.accounts.map { it.issuer })
    }

    // Um QR de um lote do Google Authenticator: a conta [issuer] e os campos batch_size, batch_index e batch_id.
    private fun part(issuer: String, index: Int, size: Int = 3, id: Int = 77): String {
        val otp = byteArrayOf(0x0A, 0x05, 1, 2, 3, 4, 5, 0x12, 0x01, 0x61, 0x1A, issuer.length.toByte()) + issuer.encodeToByteArray() +
            byteArrayOf(0x20, 0x01, 0x28, 0x01, 0x30, 0x02)
        val payload = byteArrayOf(0x0A, otp.size.toByte()) + otp + byteArrayOf(0x10, 0x01, 0x18, size.toByte(), 0x20, index.toByte(), 0x28, id.toByte())
        return "otpauth-migration://offline?data=" + Base64.encode(payload).replace("+", "%2B").replace("/", "%2F").replace("=", "%3D")
    }

    @Test
    fun theQrCodesOfOneGoogleBatchAreHeldUntilTheLastArrivesThenImportedTogether() = runTest {
        val add = setup().add
        assertEquals(ScanResult.Partial(1, 3), add.onScan(part("C", index = 2)))
        assertEquals(ScanResult.Partial(2, 3), add.onScan(part("A", index = 0)))
        assertEquals(ScanResult.Partial(2, 3), add.onScan(part("A", index = 0)))
        val done = assertIs<ScanResult.Migration>(add.onScan(part("B", index = 1)))
        assertEquals(listOf("A", "B", "C"), done.report.accounts.map { it.issuer })
        assertNull(done.report.batch)
        assertEquals(ScanResult.Partial(1, 3), add.onScan(part("A", index = 0)))
    }

    @Test
    fun aQrFromAnotherGoogleExportDropsTheBatchBeingCollected() = runTest {
        val add = setup().add
        add.onScan(part("A", index = 0))
        assertEquals(ScanResult.Partial(1, 2), add.onScan(part("X", index = 1, size = 2, id = 5)))
        val done = assertIs<ScanResult.Migration>(add.onScan(part("Y", index = 0, size = 2, id = 5)))
        assertEquals(listOf("Y", "X"), done.report.accounts.map { it.issuer })
    }

    @Test
    fun aQrFoundInAPictureGoesThroughTheSamePathAsTheCamera() = runTest {
        val s = setup()
        assertEquals(s.add.onScan(GITHUB), s.add.onImage(QrImageResult.Found(GITHUB)))
        s.repo.add(parsed())
        assertIs<ScanResult.Duplicate>(s.add.onImage(QrImageResult.Found(GITHUB)))
        assertEquals(s.add.onScan("https://example.com"), s.add.onImage(QrImageResult.Found("https://example.com")))
    }

    @Test
    fun aGoogleExportQrInAPictureCarriesItsAccountsToTheImport() = runTest {
        val r = assertIs<ScanResult.Migration>(setup().add.onImage(QrImageResult.Found(MIGRATION)))
        assertEquals(listOf("B"), r.report.accounts.map { it.issuer })
    }

    @Test
    fun aPictureWithoutAQrOrUnreadableExplainsAndACanceledPickerSaysNothing() = runTest {
        val add = setup().add
        assertEquals(ScanResult.Invalid("Não encontramos um QR nessa imagem. Tente uma captura mais nítida."), add.onImage(QrImageResult.NoQr))
        assertEquals(ScanResult.Invalid("Não foi possível abrir essa imagem."), add.onImage(QrImageResult.Unreadable))
        assertNull(add.onImage(QrImageResult.Canceled))
    }

    @Test
    fun saveAddsTheAccount() = runTest {
        val s = setup()
        assertEquals("GitHub", assertIs<AddResult.Added>(s.add.save(parsed())).account.issuer)
        assertEquals(1, s.repo.vault.value.accounts.size)
    }

    @Test
    fun keepBothAddsASecondEntryWithTheSameName() = runTest {
        val s = setup()
        s.repo.add(parsed())
        s.add.keepBoth(parsed())
        assertEquals(2, s.repo.vault.value.accounts.size)
    }

    @Test
    fun replaceSwapsTheSecretAndKeepsIdNicknameAndGroup() = runTest {
        val s = setup()
        s.repo.add(parsed())
        val old = s.repo.vault.value.accounts.single()
        s.repo.updateAccount(old.id) { it.copy(nickname = "Pessoal", groupId = "g1") }
        val saved = s.repo.vault.value.accounts.single()
        val fresh = ParsedAccount("GitHub", "sidneyroberto9", TotpParams(Base32.decode("JBSWY3DPEHPK3PXP"), HashAlgorithm.SHA256, 8, 60))
        s.add.replace(saved, fresh)
        val now = s.repo.vault.value.accounts.single()
        assertEquals(saved.id, now.id)
        assertEquals("Pessoal", now.nickname)
        assertEquals("g1", now.groupId)
        assertEquals(HashAlgorithm.SHA256, now.algorithm)
        assertEquals(8, now.digits)
        assertEquals(60, now.periodSeconds)
    }

    @Test
    fun aTypedKeyIsAcceptedWithSpacesAndAnyCase() {
        val form = EnterKeyForm(issuer = "GitHub", label = "sid", secret = normalizeSecret("jbsw y3dp ehpk 3pxp"))
        assertNull(form.secretError)
        assertEquals(true, form.canSave)
        assertEquals("JBSWY3DPEHPK3PXP", Base32.encode(form.toParsed().params.secret))
    }

    @Test
    fun normalizingDropsSpacesBreaksTabsAndHyphens() {
        assertEquals("JBSWY3DPEHPK3PXP", normalizeSecret(" jbsw-y3dp\tehpk\r\n3pxp "))
    }

    @Test
    fun aKeyOutsideBase32NamesTheOffendingCharacter() {
        assertEquals(
            "O 1 no início não existe em Base32. Use só letras A–Z e números 2–7.",
            EnterKeyForm(issuer = "GitHub", secret = normalizeSecret("123")).secretError,
        )
        assertEquals(
            "O 1 no fim não existe em Base32. Use só letras A–Z e números 2–7.",
            EnterKeyForm(secret = normalizeSecret("JBSW Y3DP EHPK 3PX1")).secretError,
        )
        assertEquals(
            "O 8 na posição 3 não existe em Base32. Use só letras A–Z e números 2–7.",
            EnterKeyForm(secret = normalizeSecret("AB8D")).secretError,
        )
    }

    @Test
    fun saveNeedsAServiceAndAKeyThatDecodes() {
        assertEquals(false, EnterKeyForm(issuer = "", secret = "JBSWY3DPEHPK3PXP").canSave)
        assertEquals(false, EnterKeyForm(issuer = "GitHub", secret = "").canSave)
        assertEquals(false, EnterKeyForm(issuer = "GitHub", secret = "123").canSave)
        assertEquals(false, EnterKeyForm(issuer = "GitHub", secret = "A").canSave)
    }

    @Test
    fun theAdvancedOptionsReachTheAccount() {
        val p = EnterKeyForm(
            issuer = "GitHub", label = " sid ", secret = "JBSWY3DPEHPK3PXP",
            algorithm = HashAlgorithm.SHA512, digits = 9, period = "45",
        ).toParsed()
        assertEquals("sid", p.label)
        assertEquals(HashAlgorithm.SHA512, p.params.algorithm)
        assertEquals(9, p.params.digits)
        assertEquals(45, p.params.periodSeconds)
    }

    @Test
    fun thePeriodIsTypedInSecondsFrom15To120() {
        val form = EnterKeyForm(issuer = "GitHub", secret = "JBSWY3DPEHPK3PXP")
        assertEquals(30, form.toParsed().params.periodSeconds)
        assertEquals(15, form.copy(period = "15").toParsed().params.periodSeconds)
        assertEquals(120, form.copy(period = " 120 ").toParsed().params.periodSeconds)
        for (bad in listOf("", "14", "121", "abc", "30.5")) {
            assertEquals(false, form.copy(period = bad).canSave, bad)
            assertEquals("Use um período de 15 a 120 segundos.", form.copy(period = bad).periodError, bad)
        }
        assertNull(form.periodError)
    }
}
