package dev.sid.klefki.ui.screens.backup

import dev.sid.klefki.ui.hasFieldLabel
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.backup.ImportReport
import dev.sid.klefki.backup.Skipped
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Vault
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.FileTooLargeException
import dev.sid.klefki.platform.PickedFile
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import dev.sid.klefki.vault.VaultCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PASSWORD = "uma-senha-longa-1"

private fun account(i: Int) = Account(
    id = "id$i", issuer = "Serviço $i", label = "conta$i", secretBase32 = Base32.encode("segredo-$i".encodeToByteArray()),
    algorithm = HashAlgorithm.SHA1, digits = 6, periodSeconds = 30, createdAt = 10L,
)

private fun parsedOf(i: Int) = ParsedAccount("Serviço $i", "conta$i", TotpParams(Base32.decode(Base32.encode("segredo-$i".encodeToByteArray()))))

private fun backup(count: Int, name: String = "klefki-2026-12-14.totp") = runBlocking {
    PickedFile(name, BackupFile.write(Vault(accounts = (1..count).map(::account)), PASSWORD))
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class ImportScreenTest {
    private fun ComposeUiTest.show(f: Fixture) {
        setContent { Phone { AppRoutes(f.app) } }
        waitForIdle()
    }

    private fun Fixture.existing(vararg ids: Int) = runBlocking { ids.forEach { app.repo.add(parsedOf(it)) } }

    private fun ComposeUiTest.openBackup(password: String = PASSWORD) {
        onNodeWithText("Backup do Klefki").performClick()
        waitForText("Senha do backup")
        onNode(hasFieldLabel("Senha")).performTextInput(password)
        onNodeWithText("Abrir").performClick()
    }

    @Test
    fun showsTheSourcesOfFrame63() = runComposeUiTest {
        val f = Fixture(Route.Import, listOf("Existente" to "x"))
        show(f)
        listOf(
            "Importar backup", "Contas que já existem no app são ignoradas. Nada é apagado.", "origem",
            "Backup do Klefki", "Arquivo .totp com senha", "Google Authenticator", "Ler QR de exportação",
            "Aegis / 2FAS", "Arquivo .json", "Lista otpauth://", "Colar texto, um link por linha",
        ).forEach { onNodeWithText(it).assertExists() }
        capture("import-6-3")
        f.scope.cancel()
    }

    @Test
    fun googleAuthenticatorOpensTheScanner() = runComposeUiTest {
        val f = Fixture(Route.Import, listOf("Existente" to "x"))
        show(f)
        onNodeWithText("Google Authenticator").performClick()
        waitForIdle()
        assertEquals(Route.ScanQr, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun theBackupAsksForThePasswordInTheDialogOfFrame65() = runComposeUiTest {
        val f = Fixture(Route.Import, listOf("Existente" to "x"))
        f.platform.files.toOpen = backup(3)
        show(f)
        onNodeWithText("Backup do Klefki").performClick()
        waitForText("Senha do backup")
        listOf("klefki-2026-12-14.totp", "A mesma usada ao exportar", "Cancelar", "Abrir").forEach { onNodeWithText(it).assertExists() }
        onNode(hasFieldLabel("Senha")).performTextInput("senha-errada")
        capture("import-6-5-password")
        f.scope.cancel()
    }

    @Test
    fun aWrongPasswordKeepsTheDialogWithTheReasonOnTheField() = runComposeUiTest {
        val f = Fixture(Route.Import, listOf("Existente" to "x"))
        f.platform.files.toOpen = backup(3)
        show(f)
        openBackup("senha-errada")
        waitForText("Senha incorreta. Use a mesma senha do backup.")
        onNodeWithText("Senha do backup").assertExists()
        capture("import-6-5-wrong")
        f.scope.cancel()
    }

    @Test
    fun thePreviewHasFourteenAccountsTwoRepeatedAndImportsTwelve() = runComposeUiTest {
        val f = Fixture(Route.Import)
        f.existing(3, 9)
        f.platform.files.toOpen = backup(14)
        show(f)
        openBackup()
        waitForText("Importar 12 contas")
        listOf("Prévia", "14 contas no arquivo", "2 já existem e ficam de fora", "Serviço 1").forEach { onNodeWithText(it).assertExists() }
        assertTrue(has("conta3 · já existe"))
        capture("import-6-5-preview")

        onNodeWithText("Importar 12 contas").performClick()
        waitForText("Importação concluída")
        listOf("Origem", "Backup do Klefki", "Importadas", "12", "Já existiam", "2", "Arquivo", "klefki-2026-12-14.totp")
            .forEach { onNodeWithText(it).assertExists() }
        assertEquals(14, f.app.repo.vault.value.accounts.size)
        capture("import-6-5-done")

        onNodeWithText("Ver contas").performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun importingShowsTheProgressAndCancelStops() = runComposeUiTest {
        val f = Fixture(Route.Import)
        f.existing(3, 9)
        f.platform.files.toOpen = backup(14)
        show(f)
        openBackup()
        waitForText("Importar 12 contas")
        val gate = CompletableDeferred<Unit>()
        f.platform.secureStore.gate = gate

        onNodeWithText("Importar 12 contas").performClick()
        waitForText("Importando contas")
        listOf("0 de 12", "Salvando Serviço 1", "Cancelar").forEach { onNodeWithText(it).assertExists() }
        assertTrue(has("Importando"))
        capture("import-6-5-importing")

        onNodeWithText("Cancelar").performClick()
        gate.complete(Unit)
        waitForText("Importação concluída")
        assertEquals(3, f.app.repo.vault.value.accounts.size)
        f.scope.cancel()
    }

    @Test
    fun aPdfShowsTheReasonTheFileAndAnotherFileButtonWithoutAskingForAPassword() = runComposeUiTest {
        val f = Fixture(Route.Import, listOf("Existente" to "x"))
        f.platform.files.toOpen = PickedFile("fatura-nubank-dez.pdf", ByteArray(188_416) { 1 })
        show(f)
        onNodeWithText("Backup do Klefki").performClick()
        waitForText("Escolher outro arquivo")
        onNodeWithText("Senha do backup").assertDoesNotExist()
        listOf(
            "Não foi possível ler o arquivo. Formatos aceitos: .totp e .json.", "Arquivo", "fatura-nubank-dez.pdf", "Tamanho", "184 KB", "Cancelar",
        ).forEach { onNodeWithText(it).assertExists() }
        capture("import-6-5-invalid")

        f.platform.files.toOpen = backup(2)
        onNodeWithText("Escolher outro arquivo").performClick()
        waitForText("Senha do backup")
        f.scope.cancel()
    }

    @Test
    fun aFileThatCannotBeReadShowsTheReasonWithoutTheFileCard() = runComposeUiTest {
        val f = Fixture(Route.Import, listOf("Existente" to "x"))
        f.platform.files.openError = FileTooLargeException(5 * 1024 * 1024)
        show(f)
        onNodeWithText("Backup do Klefki").performClick()
        waitForText("Escolher outro arquivo")
        onNodeWithText("O arquivo é grande demais. O limite é de 5 MB.").assertExists()
        onNodeWithText("Tamanho").assertDoesNotExist()
        f.scope.cancel()
    }

    @Test
    fun aPastedListBecomesAPreview() = runComposeUiTest {
        val f = Fixture(Route.Import, listOf("Existente" to "x"))
        show(f)
        onNodeWithText("Lista otpauth://").performClick()
        waitForIdle()
        onNode(hasFieldLabel("Links")).performTextInput("otpauth://totp/GitHub:sid?secret=JBSWY3DPEHPK3PXP&issuer=GitHub")
        onNodeWithText("Ver prévia").performClick()
        waitForText("Importar 1 conta")
        onNodeWithText("1 conta na lista").assertExists()
        f.scope.cancel()
    }

    @Test
    fun accountsFromAMigrationQrOpenThePreviewAtOnce() = runComposeUiTest {
        val f = Fixture(Route.Import)
        f.app.pendingImport = ImportReport(listOf(parsedOf(1), parsedOf(2)))
        show(f)
        onNodeWithText("Importar 2 contas").assertExists()
        onNodeWithText("2 contas no QR").assertExists()
        f.scope.cancel()
    }

    @Test
    fun thePreviewAndTheDoneStepListTheIgnoredEntries() = runComposeUiTest {
        val f = Fixture(Route.Import)
        f.app.pendingImport = ImportReport(
            listOf(parsedOf(1)),
            listOf(Skipped("Valve · gabe", "Steam não é suportado"), Skipped("Acme · x", "7 dígitos não são suportados")),
        )
        show(f)
        listOf(
            "2 ignoradas", "Valve · gabe", "Steam não é suportado",
            "Acme · x", "7 dígitos não são suportados",
        ).forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("Importar 1 conta").performClick()
        waitForText("Importação concluída")
        listOf(
            "2 ignoradas", "Valve · gabe", "Steam não é suportado",
            "7 dígitos não são suportados",
        ).forEach { onNodeWithText(it).assertExists() }
        f.scope.cancel()
    }

    @Test
    fun aCorruptVaultOffersTheCloudAndTheKlefkiBackupAndConfirmsBeforeReplacing() = runComposeUiTest {
        val platform = FakePlatform(secureStore = FakeSecureStore("isto não é json".encodeToByteArray()))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val app = AppState(platform, { 52_367L }, scope, start = Route.Lock)
        runBlocking { app.repo.load() }
        app.push(Route.Import)
        platform.files.toOpen = backup(2)
        setContent { Phone { AppRoutes(app) } }
        waitForIdle()
        onNodeWithText("Google Authenticator").assertDoesNotExist()
        onNodeWithText("Aegis / 2FAS").assertDoesNotExist()
        onNodeWithText("Restaurar da nuvem").assertExists()
        capture("import-corrupt")

        openBackup()
        waitForText("Substituir o cofre?")
        listOf("As contas deste aparelho não puderam ser lidas. Restaurar este backup as substitui.", "Restaurar").forEach { onNodeWithText(it).assertExists() }
        assertEquals(0, platform.secureStore.writes)
        capture("import-corrupt-confirm")

        onNodeWithText("Restaurar").performClick()
        waitForText("Serviço 1")
        assertEquals(Route.Codes, app.route.value)
        onNodeWithText("Serviço 2").assertExists()
        assertEquals("isto não é json", platform.secureStore.quarantined.single().decodeToString())
        scope.cancel()
    }

    @Test
    fun aCorruptVaultWithAQuarantinedCopyOffersToRecoverItAndRestoresAfterConfirming() = runComposeUiTest {
        val store = FakeSecureStore("isto não é json".encodeToByteArray())
        store.quarantined += VaultCodec.encode(Vault(accounts = (1..2).map(::account)))
        val platform = FakePlatform(secureStore = store)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val app = AppState(platform, { 52_367L }, scope, start = Route.Lock)
        runBlocking { app.repo.load() }
        app.push(Route.Import)
        setContent { Phone { AppRoutes(app) } }
        waitForIdle()
        waitForText("Cópia guardada do cofre")
        onNodeWithText("O cofre que o app guardou antes de ser trocado").assertExists()

        onNodeWithText("Cópia guardada do cofre").performClick()
        waitForText("Substituir o cofre?")
        onNodeWithText("Restaurar").performClick()
        waitForText("Serviço 1")
        assertEquals(Route.Codes, app.route.value)
        scope.cancel()
    }

    @Test
    fun restoringShowsBusyDisablesBothButtonsAndRunsOnce() = runComposeUiTest {
        val platform = FakePlatform(secureStore = FakeSecureStore("isto não é json".encodeToByteArray()))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val app = AppState(platform, { 52_367L }, scope, start = Route.Lock)
        runBlocking { app.repo.load() }
        app.push(Route.Import)
        platform.files.toOpen = backup(2)
        setContent { Phone { AppRoutes(app) } }
        waitForIdle()
        openBackup()
        waitForText("Substituir o cofre?")
        val gate = CompletableDeferred<Unit>()
        platform.secureStore.gate = gate

        onNodeWithText("Restaurar").performClick()
        waitForIdle()
        onNodeWithText("Restaurar").assertIsNotEnabled()
        onNodeWithText("Cancelar").assertIsNotEnabled()
        gate.complete(Unit)
        waitForText("Serviço 1")

        assertEquals(1, platform.secureStore.writes)
        assertEquals(Route.Codes, app.route.value)
        scope.cancel()
    }

    @Test
    fun lockingWhileTheFilePickerIsOpenDropsTheResult() = runComposeUiTest {
        val f = Fixture(Route.Import, listOf("Existente" to "x"))
        val gate = CompletableDeferred<Unit>()
        f.platform.files.gate = gate
        f.platform.files.toOpen = backup(3)
        f.platform.biometric.hold = true
        show(f)
        onNodeWithText("Backup do Klefki").performClick()
        waitForIdle()

        f.app.lockNow()
        waitForIdle()
        gate.complete(Unit)
        waitForIdle()

        assertEquals(Route.Lock, f.app.route.value)
        onNodeWithText("Senha do backup").assertDoesNotExist()
        assertEquals(1, f.app.repo.vault.value.accounts.size)
        f.scope.cancel()
    }
}
