package dev.sid.klefki.ui.screens.backup

import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.backup.ImportError
import dev.sid.klefki.backup.ImportReport
import dev.sid.klefki.backup.Skipped
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.platform.FileTooLargeException
import dev.sid.klefki.platform.PickedFile
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.vault.LoadResult
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertContentEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

private const val PASSWORD = "uma-senha-longa-1"

private fun parsed(issuer: String, label: String = "sid", secret: String = "JBSWY3DPEHPK3PXP") =
    ParsedAccount(issuer, label, TotpParams(Base32.decode(secret)))

// 52_367 s = 14:32:47 de 1970-01-01 em UTC.
private class Setup(scope: TestScope, val platform: FakePlatform = FakePlatform(), start: Route = Route.ExportBackup) {
    val visible = MutableStateFlow(true)
    val time = TestTimeSource()
    val app = AppState(platform, { 52_367L }, scope.backgroundScope, visible = visible, start = start, timeSource = time)

    suspend fun load(vararg issuers: String): Setup {
        app.repo.load()
        issuers.forEach { app.repo.add(parsed(it, secret = Base32.encode(it.encodeToByteArray()))) }
        return this
    }

    fun hideFor(seconds: Int) {
        visible.value = false
        time += seconds.seconds
        visible.value = true
    }
}

class BackupStateTest {
    @Test
    fun differentPasswordsBlockExportAndExplainWhy() {
        val c = checkPasswords("uma-senha-longa-1", "uma-senha-longa-2")
        assertTrue(c.mismatch)
        assertFalse(c.canExport)
        assertTrue(c.strong)
    }

    @Test
    fun aShortPasswordShowsHowFarItIsAndBlocksExportEvenWhenConfirmed() {
        val c = checkPasswords("12345678", "12345678")
        assertFalse(c.mismatch)
        assertFalse(c.strong)
        assertFalse(c.canExport)
        assertEquals("8 de 12 caracteres", c.hint)
        assertEquals(8f / 12f, c.progress)
    }

    @Test
    fun aTwelveCharacterMatchingPasswordIsStrongAndExportable() {
        val c = checkPasswords("cavalo-bateria-9", "cavalo-bateria-9")
        assertTrue(c.canExport)
        assertEquals("Tamanho OK", c.hint)
        assertEquals(1f, c.progress)
    }

    @Test
    fun longButTrivialPasswordsAreRefusedWithAReason() {
        listOf("aaaaaaaaaaaa", "123456789012", "012345678901", "987654321098", "abcdefghijkl", "abababababab", "Password1234", "senha1234567").forEach { weak ->
            val c = checkPasswords(weak, weak)
            assertFalse(c.canExport, weak)
            assertFalse(c.strong, weak)
            assertEquals(TRIVIAL_PASSWORD, c.hint, weak)
        }
    }

    @Test
    fun aConfirmationThatIsStillAPrefixIsNotAMismatchYet() {
        val c = checkPasswords("uma-senha-longa-1", "uma-senha")
        assertFalse(c.mismatch)
        assertFalse(c.canExport)
    }

    @Test
    fun exportingSavesAnEncryptedBackupNamedWithTheLocalDateAndRemembersIt() = runTest {
        val s = Setup(this, FakePlatform(clockSettings = dev.sid.klefki.testing.FakeClockSettings(-3 * 3_600))).load("GitHub", "Google")
        val export = ExportState(s.app)

        export.export(PASSWORD)

        val (name, mime, bytes) = s.platform.files.saved.single()
        assertEquals(BackupFile.suggestedName(52_367L - 3 * 3_600), name)
        assertEquals("application/octet-stream", mime)
        val restored = BackupFile.read(bytes, PASSWORD).getOrThrow()
        assertEquals(listOf("GitHub", "Google"), restored.accounts.map { it.issuer })
        val saved = assertIs<ExportUi.Saved>(export.ui.value)
        assertEquals(ExportUi.Saved(name, 2, bytes.size), saved)
        val settings = s.app.repo.vault.value.settings
        assertEquals(52_367L, settings.lastBackupAt)
        assertEquals(2, settings.lastBackupAccounts)
    }

    @Test
    fun aProviderThatTruncatesTheFileFailsTheExportAndRecordsNothing() = runTest {
        val s = Setup(this).load("GitHub")
        s.platform.files.truncateTo = 10
        val export = ExportState(s.app)

        export.export(PASSWORD)

        assertEquals(ExportUi.Form(EXPORT_FAILED), export.ui.value)
        assertNull(s.app.repo.vault.value.settings.lastBackupAt)
    }

    @Test
    fun aBackupThatFailsVerificationIsDeletedInsteadOfLeftInTheFolder() = runTest {
        val s = Setup(this).load("GitHub")
        s.platform.files.truncateTo = 10
        val export = ExportState(s.app)

        export.export(PASSWORD)

        assertEquals(ExportUi.Form(EXPORT_FAILED), export.ui.value)
        assertTrue(s.platform.files.saved.isEmpty())
    }

    @Test
    fun aProviderThatRefusesToDeleteTheBadBackupStillReportsTheOriginalFailure() = runTest {
        val s = Setup(this).load("GitHub")
        s.platform.files.truncateTo = 10
        s.platform.files.deleteError = Exception("recusado")
        val export = ExportState(s.app)

        export.export(PASSWORD)

        assertEquals(ExportUi.Form(EXPORT_FAILED), export.ui.value)
    }

    @Test
    fun cancelingThePickerLeavesTheFormAndDoesNotRecordABackup() = runTest {
        val s = Setup(this).load("GitHub")
        s.platform.files.saveResult = false
        val export = ExportState(s.app)

        export.export(PASSWORD)

        assertEquals(ExportUi.Form(null), export.ui.value)
        assertNull(s.app.repo.vault.value.settings.lastBackupAt)
    }

    @Test
    fun exportingAsksForBiometricsFirst() = runTest {
        val s = Setup(this).load("GitHub")
        val export = ExportState(s.app)

        export.export(PASSWORD)

        assertEquals("Exportar backup", s.platform.biometric.prompts.single().first)
        assertIs<ExportUi.Saved>(export.ui.value)
    }

    @Test
    fun withoutBiometricSuccessNothingIsWrittenNorRecorded() = runTest {
        val s = Setup(this).load("GitHub")
        val export = ExportState(s.app)

        s.platform.biometric.result = AuthResult.Canceled
        export.export(PASSWORD)
        assertEquals(ExportUi.Form(null), export.ui.value)

        s.platform.biometric.result = AuthResult.Error("sensor bloqueado")
        export.export(PASSWORD)
        assertEquals(ExportUi.Form("Não foi possível confirmar que é você."), export.ui.value)

        assertTrue(s.platform.files.saved.isEmpty())
        assertNull(s.app.repo.vault.value.settings.lastBackupAt)
    }

    @Test
    fun aDeviceWithoutScreenLockStillExports() = runTest {
        val s = Setup(this).load("GitHub")
        s.platform.biometric.result = AuthResult.NoDeviceCredential
        val export = ExportState(s.app)

        export.export(PASSWORD)

        assertIs<ExportUi.Saved>(export.ui.value)
        assertEquals(1, s.platform.files.saved.size)
    }

    @Test
    fun aFailedWriteShowsTheReasonKeepsTheFormAndDoesNotRecordABackup() = runTest {
        val s = Setup(this).load("GitHub")
        s.platform.files.saveError = Exception("sem espaço")
        val export = ExportState(s.app)

        export.export(PASSWORD)

        assertEquals(ExportUi.Form("Não foi possível salvar o backup. Confira o espaço do aparelho e tente de novo."), export.ui.value)
        assertNull(s.app.repo.vault.value.settings.lastBackupAt)

        s.platform.files.saveError = null
        export.export(PASSWORD)
        assertIs<ExportUi.Saved>(export.ui.value)
    }

    @Test
    fun theFilePickerRunsInsideExternalSoLeavingTheAppDoesNotLockIt() = runTest {
        val s = Setup(this).load("GitHub")
        s.app.repo.updateSettings { it.copy(lockAfterSeconds = 0) }
        val gate = CompletableDeferred<Unit>()
        s.platform.files.gate = gate
        val export = ExportState(s.app)

        val job = launch { export.export(PASSWORD) }
        s.platform.files.waiting.await()
        s.hideFor(1)
        assertEquals(Route.ExportBackup, s.app.route.value)

        gate.complete(Unit)
        job.join()
        assertIs<ExportUi.Saved>(export.ui.value)
        assertEquals(1, s.platform.files.saved.size)
    }

    @Test
    fun anEmptyVaultCannotBeExported() = runTest {
        val s = Setup(this).load()
        val export = ExportState(s.app)
        assertEquals(0, export.accounts)
        assertFalse(export.canExport)
    }

    @Test
    fun sizesReadLikeTheFrames() {
        assertEquals("812 B", formatSize(812))
        assertEquals("3,1 KB", formatSize(3_174))
        assertEquals("184 KB", formatSize(188_416))
        assertEquals("2,0 MB", formatSize(2 * 1_024 * 1_024))
    }

    // ---- Importar ----

    private fun account(i: Int, nickname: String? = null, group: String? = null) = Account(
        id = "id$i", issuer = "Serviço $i", label = "conta$i", nickname = nickname,
        secretBase32 = Base32.encode("segredo-$i".encodeToByteArray()), algorithm = HashAlgorithm.SHA1,
        digits = 6, periodSeconds = 30, groupId = group, createdAt = 10L,
    )

    private fun parsedOf(i: Int) = ParsedAccount("Serviço $i", "conta$i", TotpParams(Base32.decode(Base32.encode("segredo-$i".encodeToByteArray()))))

    private suspend fun backupOf(vault: Vault, name: String = "klefki-1970-01-01.totp") =
        PickedFile(name, BackupFile.write(vault, PASSWORD))

    @Test
    fun aKlefkiBackupIntoAVaultWithAccountsShowsAPreviewWithTheRepeatedOnesUnchecked() = runTest {
        val s = Setup(this, start = Route.Import).load()
        listOf(3, 9).forEach { s.app.repo.add(parsedOf(it)) }
        s.platform.files.toOpen = backupOf(Vault(accounts = (1..14).map { account(it) }))
        val import = ImportState(s.app)

        import.pick(ImportKind.Klefki)
        assertEquals(ImportUi.Password(s.platform.files.toOpen!!, wrong = false), import.ui.value)
        import.openBackup(PASSWORD)

        val preview = assertIs<ImportUi.Preview>(import.ui.value)
        assertEquals(14, preview.rows.size)
        assertEquals(listOf(3, 9), preview.rows.withIndex().filter { it.value.duplicate }.map { it.index + 1 })
        assertEquals(12, preview.selectedCount)
        assertEquals(2, preview.duplicates)
        assertTrue(preview.rows.none { it.duplicate && it.selected })
    }

    @Test
    fun importingTheSelectedAccountsKeepsNicknamesSkipsRepeatedOnesAndSummarizes() = runTest {
        val s = Setup(this, start = Route.Import).load()
        listOf(3, 9).forEach { s.app.repo.add(parsedOf(it)) }
        s.platform.files.toOpen = backupOf(Vault(accounts = (1..14).map { account(it, nickname = if (it == 1) "Pessoal" else null) }))
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)

        import.importSelected()

        assertEquals(ImportUi.Done(ImportKind.Klefki, "klefki-1970-01-01.totp", imported = 12, ignored = 2), import.ui.value)
        val accounts = s.app.repo.vault.value.accounts
        assertEquals(14, accounts.size)
        assertEquals("Pessoal", accounts.first { it.issuer == "Serviço 1" }.nickname)
    }

    @Test
    fun uncheckingARowLeavesItOutAndTheCountFollows() = runTest {
        val s = Setup(this, start = Route.Import).load("Existente")
        s.platform.files.toOpen = backupOf(Vault(accounts = (1..3).map { account(it) }))
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)

        import.toggle(0)
        assertEquals(2, assertIs<ImportUi.Preview>(import.ui.value).selectedCount)
        import.importSelected()

        assertEquals(listOf("Existente", "Serviço 2", "Serviço 3"), s.app.repo.vault.value.accounts.map { it.issuer })
    }

    @Test
    fun aDuplicateRowCannotBeChecked() = runTest {
        val s = Setup(this, start = Route.Import).load()
        s.app.repo.add(parsedOf(1))
        s.platform.files.toOpen = backupOf(Vault(accounts = (1..2).map { account(it) }))
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)

        import.toggle(0)

        assertFalse(assertIs<ImportUi.Preview>(import.ui.value).rows[0].selected)
    }

    @Test
    fun aWrongPasswordKeepsThePasswordStepSoTheUserCanTryAgain() = runTest {
        val s = Setup(this, start = Route.Import).load("Existente")
        s.platform.files.toOpen = backupOf(Vault(accounts = listOf(account(1))))
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)

        import.openBackup("senha-errada-123")
        assertEquals(ImportUi.Password(s.platform.files.toOpen!!, wrong = true), import.ui.value)

        import.openBackup(PASSWORD)
        assertIs<ImportUi.Preview>(import.ui.value)
    }

    @Test
    fun aPdfIsInvalidRightAfterPickingWithNoPasswordAsked() = runTest {
        val s = Setup(this, start = Route.Import).load("Existente")
        val pdf = PickedFile("fatura-nubank-dez.pdf", "%PDF-1.7\u0000\u0001binary".encodeToByteArray())
        s.platform.files.toOpen = pdf
        val import = ImportState(s.app)

        import.pick(ImportKind.Klefki)

        assertEquals(
            ImportUi.Invalid("Não foi possível ler o arquivo. Formatos aceitos: .totp e .json.", pdf),
            import.ui.value,
        )
    }

    @Test
    fun aFileOverTheLimitSaysItIsTooLargeNotThatTheFormatIsWrong() = runTest {
        val s = Setup(this, start = Route.Import).load("Existente")
        s.platform.files.openError = FileTooLargeException(5 * 1024 * 1024)
        val import = ImportState(s.app)
        val tooLarge = ImportUi.Invalid("O arquivo é grande demais. O limite é de 5 MB.", null)

        import.pick(ImportKind.Klefki)
        assertEquals(tooLarge, import.ui.value)

        import.back()
        import.pick(ImportKind.Aegis)
        assertEquals(tooLarge, import.ui.value)
    }

    @Test
    fun aFileTheSystemCannotOpenSaysSoWithoutBlamingTheFormat() = runTest {
        val s = Setup(this, start = Route.Import).load("Existente")
        s.platform.files.openError = Exception("sem acesso")
        val import = ImportState(s.app)

        import.pick(ImportKind.Klefki)

        assertEquals(ImportUi.Invalid("Não foi possível abrir o arquivo. Tente de novo ou escolha outro.", null), import.ui.value)
    }

    @Test
    fun cancelingThePickerStaysOnTheSources() = runTest {
        val s = Setup(this, start = Route.Import).load()
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)
        assertEquals(ImportUi.Sources, import.ui.value)
    }

    @Test
    fun aKlefkiBackupIntoAnEmptyVaultRestoresEverythingAndReappliesTheScreenshotSetting() = runTest {
        val s = Setup(this, start = Route.Import).load()
        val vault = Vault(
            accounts = listOf(account(1, nickname = "Pessoal", group = "g1"), account(2)),
            groups = listOf(Group("g1", "Trabalho", expanded = false)),
            settings = VaultSettings(blockScreenshots = false, lockAfterSeconds = 300),
        )
        s.platform.files.toOpen = backupOf(vault)
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)

        import.openBackup(PASSWORD)

        assertEquals(ImportUi.Done(ImportKind.Klefki, "klefki-1970-01-01.totp", imported = 2, ignored = 0), import.ui.value)
        assertEquals(vault, s.app.repo.vault.value)
        assertFalse(s.platform.screenSecurity.blocked)
    }

    @Test
    fun aKlefkiBackupIntoAVaultWithOnlyTrashedAccountsIsPreviewedInsteadOfReplacingTheTrash() = runTest {
        val s = Setup(this, start = Route.Import).load("Lixo")
        s.app.repo.trash(s.app.repo.vault.value.accounts.single().id)
        s.platform.files.toOpen = backupOf(Vault(accounts = listOf(account(1), account(2))))
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)

        import.openBackup(PASSWORD)

        assertIs<ImportUi.Preview>(import.ui.value)
        assertEquals(1, s.app.repo.vault.value.trash.size)
    }

    @Test
    fun theQuarantinedCopyIntoAVaultWithOnlyTrashedAccountsIsPreviewedInsteadOfReplacingTheTrash() = runTest {
        val store = FakeSecureStore()
        val s = Setup(this, FakePlatform(secureStore = store), start = Route.Import).load("Lixo")
        s.app.repo.trash(s.app.repo.vault.value.accounts.single().id)
        store.quarantined += VaultCodec.encode(Vault(accounts = listOf(account(1), account(2))))
        val import = ImportState(s.app)
        import.checkQuarantine()

        import.recoverQuarantine()

        assertIs<ImportUi.Preview>(import.ui.value)
        assertEquals(1, s.app.repo.vault.value.trash.size)
    }

    @Test
    fun aCorruptVaultOnlyOffersTheKlefkiBackupAndRestoresItAfterConfirming() = runTest {
        val garbage = "isto não é json".encodeToByteArray()
        val platform = FakePlatform(secureStore = FakeSecureStore(garbage))
        val s = Setup(this, platform, start = Route.Lock)
        assertEquals(LoadResult.Corrupt, s.app.repo.load())
        s.app.push(Route.Import)
        val vault = Vault(accounts = listOf(account(1), account(2)))
        platform.files.toOpen = backupOf(vault)
        val import = ImportState(s.app)
        assertTrue(import.recovering)

        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)
        assertEquals(ImportUi.ConfirmReplace("klefki-1970-01-01.totp", restoring = false), import.ui.value)
        assertContentEquals(garbage, platform.secureStore.bytes)

        import.confirmReplace()

        assertEquals(vault, s.app.repo.vault.value)
        assertEquals(listOf(Route.Codes), s.app.stack.value)
    }

    // K1/DATA-001: a vault saved by a newer app is never replaced. The lock screen cannot reach Import, and a replace
    // that gets there anyway fails with the file untouched and nothing copied.
    @Test
    fun aVaultFromANewerAppIsNeverReplacedByABackup() = runTest {
        val newer = """{"version":3,"pinned":["a1"]}""".encodeToByteArray()
        val platform = FakePlatform(secureStore = FakeSecureStore(newer))
        val s = Setup(this, platform, start = Route.Lock)
        assertEquals(LoadResult.UnsupportedVersion, s.app.repo.load())
        s.app.push(Route.Import)
        assertEquals(listOf(Route.Lock), s.app.stack.value)

        platform.files.toOpen = backupOf(Vault(accounts = listOf(account(1))))
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)
        import.confirmReplace()
        assertEquals("Não foi possível restaurar o backup.", (import.ui.value as ImportUi.Invalid).message)
        assertContentEquals(newer, platform.secureStore.bytes)
        assertEquals(0, platform.secureStore.writes)
        assertTrue(platform.secureStore.quarantined.isEmpty())
    }

    @Test
    fun anUnavailableVaultAsksBeforeReplacingAndSaysTheAccountsMayBeIntact() = runTest {
        val vault = Vault(accounts = listOf(account(1)))
        val store = FakeSecureStore("cofre".encodeToByteArray()).apply { readError = Exception("Keystore") }
        val platform = FakePlatform(secureStore = store)
        val s = Setup(this, platform, start = Route.Lock)
        assertEquals(LoadResult.Unavailable, s.app.repo.load())
        platform.files.toOpen = backupOf(vault)
        val import = ImportState(s.app)

        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)

        assertEquals(ImportUi.ConfirmReplace("klefki-1970-01-01.totp", restoring = false, mayBeIntact = true), import.ui.value)
        assertEquals(0, store.writes)
    }

    @Test
    fun theQuarantinedCopyOfAnUnreadableVaultRestoresAfterConfirming() = runTest {
        val store = FakeSecureStore("isto não é json".encodeToByteArray())
        store.quarantined += VaultCodec.encode(Vault(accounts = listOf(account(1), account(2))))
        val s = Setup(this, FakePlatform(secureStore = store), start = Route.Lock)
        assertEquals(LoadResult.Corrupt, s.app.repo.load())
        val import = ImportState(s.app)
        import.checkQuarantine()
        assertTrue(import.hasQuarantine.value)

        import.recoverQuarantine()
        assertEquals(ImportUi.ConfirmReplace(QUARANTINE_NAME, restoring = false), import.ui.value)
        assertEquals(0, store.writes)

        import.confirmReplace()
        assertEquals(2, s.app.repo.vault.value.accounts.size)
        assertTrue(s.app.repo.writable)
    }

    @Test
    fun theQuarantinedCopyOfAnOpenVaultIsPreviewedAndOnlyTheMissingAccountsAreOffered() = runTest {
        val store = FakeSecureStore()
        val s = Setup(this, FakePlatform(secureStore = store), start = Route.Import).load()
        s.app.repo.restore(Vault(accounts = listOf(account(1))))
        store.quarantined += VaultCodec.encode(Vault(accounts = listOf(account(1), account(2))))
        val import = ImportState(s.app)
        import.checkQuarantine()

        import.recoverQuarantine()

        val preview = assertIs<ImportUi.Preview>(import.ui.value)
        assertEquals(listOf(true, false), preview.rows.map { it.duplicate })
        assertEquals(1, preview.selectedCount)
    }

    @Test
    fun noQuarantinedCopyOffersNothing() = runTest {
        val s = Setup(this, start = Route.Import).load()
        val import = ImportState(s.app)
        import.checkQuarantine()
        assertFalse(import.hasQuarantine.value)
    }

    @Test
    fun aRestoreThatCannotKeepACopyOfTheUnreadableVaultSaysSoAndChangesNothing() = runTest {
        val garbage = "isto não é json".encodeToByteArray()
        val platform = FakePlatform(secureStore = FakeSecureStore(garbage))
        val s = Setup(this, platform, start = Route.Lock)
        s.app.repo.load()
        platform.files.toOpen = backupOf(Vault(accounts = listOf(account(1))))
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)
        platform.secureStore.failQuarantine = true

        import.confirmReplace()

        assertEquals(COPY_FAILED, (import.ui.value as ImportUi.Invalid).message)
        assertContentEquals(garbage, platform.secureStore.bytes)
        assertEquals(0, platform.secureStore.writes)
    }

    @Test
    fun decliningTheReplacementLeavesTheUnreadableFileAlone() = runTest {
        val garbage = "isto não é json".encodeToByteArray()
        val platform = FakePlatform(secureStore = FakeSecureStore(garbage))
        val s = Setup(this, platform, start = Route.Lock)
        s.app.repo.load()
        platform.files.toOpen = backupOf(Vault(accounts = listOf(account(1))))
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)

        import.cancelReplace()

        assertEquals(ImportUi.Sources, import.ui.value)
        assertContentEquals(garbage, platform.secureStore.bytes)
        assertEquals(0, platform.secureStore.writes)
    }

    private suspend fun TestScope.corruptReadyToConfirm(): Triple<Setup, ImportState, CompletableDeferred<Unit>> {
        val platform = FakePlatform(secureStore = FakeSecureStore("isto não é json".encodeToByteArray()))
        val s = Setup(this, platform, start = Route.Lock)
        s.app.repo.load()
        s.app.push(Route.Import)
        platform.files.toOpen = backupOf(Vault(accounts = listOf(account(1))))
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)
        val gate = CompletableDeferred<Unit>()
        platform.secureStore.gate = gate
        return Triple(s, import, gate)
    }

    @Test
    fun confirmingTwiceRestoresOnceAndCancelDoesNothingWhileRestoring() = runTest {
        val (s, import, gate) = corruptReadyToConfirm()

        val first = launch { import.confirmReplace() }
        val second = launch { import.confirmReplace() }
        testScheduler.runCurrent()
        assertEquals(ImportUi.ConfirmReplace("klefki-1970-01-01.totp", restoring = true), import.ui.value)
        import.cancelReplace()
        assertTrue(import.back())
        assertIs<ImportUi.ConfirmReplace>(import.ui.value)
        gate.complete(Unit)
        first.join()
        second.join()

        assertEquals(1, s.platform.secureStore.writes)
        assertEquals(listOf(Route.Codes), s.app.stack.value)
    }

    @Test
    fun lockingWhileRestoringDoesNotOpenTheCodesAfterwards() = runTest {
        val (s, import, gate) = corruptReadyToConfirm()
        val job = launch { import.confirmReplace() }
        testScheduler.runCurrent()

        s.app.lockNow()
        job.cancel()
        gate.complete(Unit)
        job.join()

        assertEquals(Route.Lock, s.app.route.value)
    }

    @Test
    fun accountsFromAMigrationQrGoStraightToThePreviewAndAreConsumed() = runTest {
        val s = Setup(this, start = Route.Import).load()
        s.app.pendingImport = ImportReport(listOf(parsedOf(1), parsedOf(2)))

        val import = ImportState(s.app)

        assertNull(s.app.pendingImport)
        val preview = assertIs<ImportUi.Preview>(import.ui.value)
        assertEquals(ImportKind.Google, preview.kind)
        assertEquals(2, preview.selectedCount)
        assertFalse(import.back())
        import.importSelected()
        assertEquals(ImportUi.Done(ImportKind.Google, null, imported = 2, ignored = 0), import.ui.value)
    }

    @Test
    fun backStepsOutOfEachStepAndFallsThroughAtTheRoot() = runTest {
        val s = Setup(this, start = Route.Import).load("Existente")
        s.platform.files.toOpen = backupOf(Vault(accounts = listOf(account(1))))
        val import = ImportState(s.app)
        assertFalse(import.back())

        import.pick(ImportKind.Klefki)
        assertTrue(import.back())
        assertEquals(ImportUi.Sources, import.ui.value)

        import.pick(ImportKind.Klefki)
        import.openBackup(PASSWORD)
        assertIs<ImportUi.Preview>(import.ui.value)
        assertTrue(import.back())
        assertEquals(ImportUi.Sources, import.ui.value)
    }

    @Test
    fun aJsonExportBecomesAPreviewAndAnEncryptedOneIsInvalid() = runTest {
        val s = Setup(this, start = Route.Import).load("Existente")
        val twoFas = """{"services":[{"name":"GitHub","secret":"JBSWY3DPEHPK3PXP","otp":{"account":"sid","tokenType":"TOTP"}}]}"""
        s.platform.files.toOpen = PickedFile("2fas.json", twoFas.encodeToByteArray())
        val import = ImportState(s.app)
        import.pick(ImportKind.Aegis)
        assertEquals(1, assertIs<ImportUi.Preview>(import.ui.value).rows.size)

        import.back()
        val encrypted = PickedFile("aegis.json", """{"db":"cifrado"}""".encodeToByteArray())
        s.platform.files.toOpen = encrypted
        import.pick(ImportKind.Aegis)
        assertEquals(ImportUi.Invalid(ImportError.EncryptedAegis.message.orEmpty(), encrypted), import.ui.value)
    }

    @Test
    fun theSkippedEntriesTravelFromTheQrToThePreviewAndTheDoneStep() = runTest {
        val s = Setup(this, start = Route.Import).load()
        val skipped = listOf(Skipped("Valve · gabe", "Steam não é suportado"))
        s.app.pendingImport = ImportReport(listOf(parsedOf(1)), skipped)

        val import = ImportState(s.app)

        val preview = assertIs<ImportUi.Preview>(import.ui.value)
        assertEquals(skipped, preview.skipped)
        import.importSelected()
        assertEquals(ImportUi.Done(ImportKind.Google, null, imported = 1, ignored = 0, skipped = skipped), import.ui.value)
    }

    @Test
    fun aPastedListBecomesAPreviewAndAnUnreadableLineIsReportedInsteadOfFailingTheList() = runTest {
        val s = Setup(this, start = Route.Import).load("Existente")
        val import = ImportState(s.app)
        import.pick(ImportKind.OtpAuth)
        assertEquals(ImportUi.Paste(null), import.ui.value)

        import.readPasted("otpauth://totp/GitHub:sid?secret=JBSWY3DPEHPK3PXP&issuer=GitHub\nnada disso\notpauth://hotp/H:h?secret=JBSWY3DPEHPK3PXP")
        val mixed = assertIs<ImportUi.Preview>(import.ui.value)
        assertEquals(1, mixed.rows.size)
        assertEquals(listOf(Skipped("Linha 2", "formato não reconhecido"), Skipped("H · h", "HOTP não é suportado")), mixed.skipped)

        import.readPasted("   ")
        assertEquals(ImportUi.Paste("Nenhuma conta TOTP encontrada."), import.ui.value)

        import.readPasted("nada disso\nnem isso")
        assertEquals(ImportUi.Paste("Não foi possível ler a linha 1."), import.ui.value)

        import.readPasted("otpauth://totp/GitHub:sid?secret=JBSWY3DPEHPK3PXP&issuer=GitHub")
        assertEquals(ImportKind.OtpAuth, assertIs<ImportUi.Preview>(import.ui.value).kind)
    }

    @Test
    fun cancelingWhileImportingKeepsWhatWasAlreadySaved() = runTest {
        val s = Setup(this, start = Route.Import).load()
        s.app.pendingImport = ImportReport((1..5).map(::parsedOf))
        val import = ImportState(s.app)
        val gate = CompletableDeferred<Unit>()
        s.platform.secureStore.gate = gate

        val job = launch { import.importSelected() }
        testScheduler.runCurrent()
        assertEquals(ImportUi.Importing(0, 5, "Serviço 1"), import.ui.value)
        import.cancelImport()
        gate.complete(Unit)
        job.join()

        assertEquals(ImportUi.Done(ImportKind.Google, null, imported = 1, ignored = 0), import.ui.value)
        assertEquals(1, s.app.repo.vault.value.accounts.size)
    }

    @Test
    fun importFilePickerRunsInsideExternalSoLeavingTheAppDoesNotLockIt() = runTest {
        val s = Setup(this, start = Route.Import).load("Existente")
        s.app.repo.updateSettings { it.copy(lockAfterSeconds = 0) }
        val gate = CompletableDeferred<Unit>()
        s.platform.files.gate = gate
        s.platform.files.toOpen = backupOf(Vault(accounts = listOf(account(1))))
        val import = ImportState(s.app)

        val job = launch { import.pick(ImportKind.Klefki) }
        s.platform.files.waiting.await()
        s.hideFor(1)
        assertEquals(Route.Import, s.app.route.value)

        gate.complete(Unit)
        job.join()
        assertIs<ImportUi.Password>(import.ui.value)
    }

    @Test
    fun aFailedRestoreShowsTheReasonWithTheFile() = runTest {
        val s = Setup(this, start = Route.Import).load()
        val file = backupOf(Vault(accounts = listOf(account(1))))
        s.platform.files.toOpen = file
        val import = ImportState(s.app)
        import.pick(ImportKind.Klefki)
        s.platform.secureStore.failWrites = true

        import.openBackup(PASSWORD)

        assertEquals(ImportUi.Invalid("Não foi possível restaurar o backup.", file), import.ui.value)
        assertEquals(0, s.app.repo.vault.value.accounts.size)
    }
}
