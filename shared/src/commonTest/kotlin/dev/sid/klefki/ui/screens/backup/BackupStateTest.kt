package dev.sid.klefki.ui.screens.backup

import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.testing.FakePlatform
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
        val c = checkPasswords("123456789012", "123456789012")
        assertTrue(c.canExport)
        assertEquals("Senha forte", c.hint)
        assertEquals(1f, c.progress)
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
    fun cancelingThePickerLeavesTheFormAndDoesNotRecordABackup() = runTest {
        val s = Setup(this).load("GitHub")
        s.platform.files.saveResult = false
        val export = ExportState(s.app)

        export.export(PASSWORD)

        assertEquals(ExportUi.Form(null), export.ui.value)
        assertNull(s.app.repo.vault.value.settings.lastBackupAt)
    }

    @Test
    fun aFailedWriteShowsTheReasonKeepsTheFormAndDoesNotRecordABackup() = runTest {
        val s = Setup(this).load("GitHub")
        s.platform.files.saveError = java.io.IOException("sem espaço")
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
}
