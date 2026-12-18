package dev.sid.klefki.ui.screens.cloud

import dev.sid.klefki.ui.hasFieldLabel
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Vault
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.PickedFile
import dev.sid.klefki.testing.FakeCloudClient
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

// 2026-12-16 14:32:47 UTC; a versão anterior foi salva às 13:52 e as mudanças sem envio começam em 13/12.
private const val DEC_16 = 1_797_431_567L
private const val DEC_16_1352 = 1_797_429_120L
private const val DEC_13 = 1_797_163_200L
private const val PASSWORD = "uma-senha-longa-1"

private fun parsed(i: Int) = ParsedAccount("Serviço $i", "conta$i", TotpParams(Base32.decode(Base32.encode("segredo-$i".encodeToByteArray()))))

/** Outro celular que já salva na nuvem [cloud] com as contas [ids]; devolve as 12 palavras dele. */
private fun otherPhone(cloud: FakeCloudClient, vararg ids: Int): List<String> = runBlocking {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val app = AppState(FakePlatform(cloud = cloud), { NOW }, scope, start = Route.Codes)
    app.repo.load()
    ids.forEach { app.repo.add(parsed(it)) }
    app.cloud.activate().also { scope.cancel() }
}

private fun Fixture.issuers() = app.repo.vault.value.accounts.map { it.issuer }.toSet()

private fun backup(count: Int) = runBlocking {
    val accounts = (1..count).map {
        Account("id$it", "Serviço $it", "conta$it", null, Base32.encode("segredo-$it".encodeToByteArray()), HashAlgorithm.SHA1, 6, 30, createdAt = 10L)
    }
    PickedFile("klefki-2026-12-14.totp", BackupFile.write(Vault(accounts = accounts), PASSWORD))
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class CloudRestoreScreensTest {
    private fun ComposeUiTest.show(f: Fixture) {
        setContent { Phone { AppRoutes(f.app) } }
        waitForIdle()
    }

    private fun ComposeUiTest.typeWords(words: List<String>) {
        onNode(hasFieldLabel("Código de recuperação")).performTextInput(words.joinToString(" "))
        waitForIdle()
    }

    @Test
    fun restoreRejectsAWrongWordWithItsPosition() = runComposeUiTest {
        val shared = FakeCloudClient()
        val words = otherPhone(shared, 1)
        val f = Fixture(Route.CloudRestore, platform = FakePlatform(cloud = shared))
        val calls = shared.calls
        show(f)
        onNodeWithText("As contas deste celular continuam. As da nuvem entram junto.").assertExists()
        onNodeWithText("Restaurar").assertIsNotEnabled()
        assertTrue(has("Cole do arquivo $CODE_FILE ou digite, separando por espaço."))
        capture("cloud-6-16")

        typeWords(words.take(6))
        onNodeWithText("6 de 12 palavras").assertExists()
        onNodeWithText("Restaurar").assertIsNotEnabled()
        // A lista começa vazia para o texto digitado ganhar o espaço que separa as duas metades.
        typeWords(listOf("") + words.drop(6).mapIndexed { i, w -> if (i == 0) "genal" else w })
        waitForText("A palavra 7 (“genal”) não está na lista. Confira a grafia.")
        onNodeWithText("Restaurar").assertIsNotEnabled()
        assertFalse(has("Cole do arquivo $CODE_FILE ou digite, separando por espaço."))
        capture("cloud-6-16-palavra")
        assertEquals(calls, shared.calls)
        f.scope.cancel()
    }

    // DATA-001: with the vault unreadable the import screen leads to the cloud, and the 12 words open the codes.
    @Test
    fun restoreFromAnUnreadableVaultLandsOnTheCodes() = runComposeUiTest {
        val shared = FakeCloudClient()
        val words = otherPhone(shared, 1, 2)
        val store = FakeSecureStore("isto não é json".encodeToByteArray())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val app = AppState(FakePlatform(cloud = shared, secureStore = store), { NOW }, scope, start = Route.Lock)
        runBlocking { app.repo.load() }
        app.push(Route.Import)
        setContent { Phone { AppRoutes(app) } }
        waitForIdle()
        onNodeWithText("Restaurar da nuvem").performClick()
        waitForIdle()
        onNodeWithText("Não foi possível abrir as contas deste aparelho. As da nuvem entram no lugar delas.").assertExists()
        typeWords(words)
        onNodeWithText("Restaurar").performClick()
        waitForText("Serviço 1")
        assertEquals(Route.Codes, app.route.value)
        assertEquals(setOf("Serviço 1", "Serviço 2"), app.repo.vault.value.accounts.map { it.issuer }.toSet())
        assertEquals(1, store.quarantined.size)
        scope.cancel()
    }

    @Test
    fun restoreWarnsBeforeSwitchingVaults() = runComposeUiTest {
        val shared = FakeCloudClient()
        val words = otherPhone(shared, 1, 2, 3)
        val f = Fixture(Route.Cloud, platform = FakePlatform(cloud = shared))
        runBlocking {
            f.app.repo.add(parsed(9))
            f.app.cloud.activate()
        }
        val root = f.cloud!!.rootB64
        f.app.push(Route.CloudRestore)
        show(f)
        typeWords(words)
        onNodeWithText("12 de 12 palavras").assertExists()
        onNodeWithText("Restaurar").assertIsEnabled()
        assertTrue(has("Cole do arquivo $CODE_FILE ou digite, separando por espaço."))

        onNodeWithText("Restaurar").performClick()
        waitForText("Trocar de nuvem?")
        capture("cloud-6-16-trocar")
        assertEquals(root, f.cloud!!.rootB64)
        assertEquals(setOf("Serviço 9"), f.issuers())

        onNodeWithText("Cancelar").performClick()
        waitForIdle()
        assertFalse(has("Trocar de nuvem?"))
        assertEquals(root, f.cloud!!.rootB64)
        assertEquals(Route.CloudRestore, f.app.route.value)

        onNodeWithText("Restaurar").performClick()
        waitForText("Trocar de nuvem?")
        onNodeWithText("Trocar e juntar").performClick()
        waitForText("Nuvem restaurada · 4 contas, 3 novas neste celular.")
        assertNotEquals(root, f.cloud!!.rootB64)
        assertEquals(setOf("Serviço 1", "Serviço 2", "Serviço 3", "Serviço 9"), f.issuers())
        assertEquals(Route.Codes, f.app.route.value)
        assertEquals(2, shared.vaults.size)
        f.scope.cancel()
    }

    @Test
    fun restoreFromFirstOpenLandsOnTheCodes() = runComposeUiTest {
        val shared = FakeCloudClient()
        val words = otherPhone(shared, 1, 2, 3)
        val f = Fixture(Route.Codes, platform = FakePlatform(cloud = shared))
        show(f)
        capture("codes-1-3")
        onNodeWithText("Restaurar da nuvem").performClick()
        waitForText("Código de recuperação")
        typeWords(words)
        onNodeWithText("Restaurar").performClick()
        waitForText("Nuvem restaurada · 3 contas, 3 novas neste celular.")
        assertEquals(Route.Codes, f.app.route.value)
        assertTrue(f.cloud!!.enabled)
        listOf("Serviço 1", "Serviço 2", "Serviço 3").forEach { onNodeWithText(it).assertExists() }
        capture("codes-1-1-restaurada")
        f.scope.cancel()
    }

    @Test
    fun theImportListOffersTheCloudFirst() = runComposeUiTest {
        val f = Fixture(Route.Import)
        show(f)
        onNodeWithText("Com as 12 palavras do código").assertExists()
        onNodeWithText("Restaurar da nuvem").performClick()
        waitForIdle()
        assertEquals(Route.CloudRestore, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun noConnectionKeepsTheWordsAndOffersToTryAgain() = runComposeUiTest {
        val shared = FakeCloudClient()
        val words = otherPhone(shared, 1)
        val f = Fixture(Route.CloudRestore, platform = FakePlatform(cloud = shared))
        show(f)
        typeWords(words)
        shared.failWith = IOException("sem rede")
        onNodeWithText("Restaurar").performClick()
        waitForText("Sem conexão. As palavras continuam aqui; tente quando a rede voltar.")
        onNodeWithText("Tentar de novo").assertIsEnabled()
        shared.failWith = null
        onNodeWithText("Tentar de novo").performClick()
        waitForText("Nuvem restaurada · 1 conta, 1 nova neste celular.")
        f.scope.cancel()
    }

    @Test
    fun aCodeWithoutACloudSaysSo() = runComposeUiTest {
        val f = Fixture(Route.CloudRestore)
        val words = otherPhone(FakeCloudClient(), 1)
        show(f)
        typeWords(words)
        val buttonTop = onNodeWithText("Restaurar").getBoundsInRoot().top
        onNodeWithText("Restaurar").performClick()
        waitForText("Nenhuma nuvem com este código. Confira as palavras; se gerou um código novo depois, use o novo.")
        assertFalse(has("Cole do arquivo $CODE_FILE ou digite, separando por espaço."))
        assertEquals(buttonTop, onNodeWithText("Tentar de novo").getBoundsInRoot().top)
        capture("cloud-6-16-404")
        f.scope.cancel()
    }

    private fun cloudWithTwoVersions(): Fixture {
        val shared = FakeCloudClient(now = { DEC_16_1352 })
        val f = Fixture(Route.Cloud, platform = FakePlatform(cloud = shared), now = DEC_16)
        runBlocking {
            f.app.repo.add(parsed(1))
            f.app.repo.add(parsed(2))
            f.app.cloud.activate()
            val gone = f.app.repo.vault.value.accounts.first { it.issuer == "Serviço 1" }.id
            f.app.repo.delete(gone)
            f.app.repo.add(parsed(3))
        }
        f.app.cloud.onUnlocked()
        assertEquals(2, f.cloud!!.lastVersion)
        return f
    }

    @Test
    fun previousVersionShowsItsDateAndAccounts() = runComposeUiTest {
        val f = cloudWithTwoVersions()
        show(f)
        waitForText("Hoje às 13:52 · restaurar não apaga nada")
        capture("cloud-6-14-versao")
        onNodeWithText("Versão anterior").performClick()
        waitForText("2 contas nesta versão")
        onNodeWithText("Salva hoje às 13:52, antes do último envio. Restaurar traz de volta as contas dela que foram apagadas ou mudadas depois. Contas criadas depois continuam.").assertExists()
        listOf("Serviço 1", "Serviço 2").forEach { onNodeWithText(it).assertExists() }
        assertFalse(has("Serviço 3"))
        onNodeWithText("Restaurar esta versão").assertIsEnabled()
        capture("cloud-6-15")
        f.scope.cancel()
    }

    @Test
    fun restoringThePreviousVersionKeepsNewAccounts() = runComposeUiTest {
        val f = cloudWithTwoVersions()
        f.app.push(Route.CloudPrevious)
        show(f)
        waitForText("2 contas nesta versão")
        onNodeWithText("Restaurar esta versão").performClick()
        waitForText("Versão anterior restaurada. 1 conta voltou; nada foi apagado.")
        assertEquals(setOf("Serviço 1", "Serviço 2", "Serviço 3"), f.issuers())
        assertEquals(Route.Cloud, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun restoringAnEditedAccountCountsAsBack() = runComposeUiTest {
        val shared = FakeCloudClient(now = { DEC_16_1352 })
        val f = Fixture(Route.Cloud, platform = FakePlatform(cloud = shared), now = DEC_16)
        runBlocking {
            f.app.repo.add(parsed(1))
            f.app.cloud.activate()
            val a = f.app.repo.vault.value.accounts.single()
            f.app.repo.updateAccount(a.id) { it.copy(label = "renomeada") }
        }
        f.app.cloud.onUnlocked()
        assertEquals(2, f.cloud!!.lastVersion)
        f.app.push(Route.CloudPrevious)
        show(f)
        waitForText("1 conta nesta versão")
        onNodeWithText("Restaurar esta versão").performClick()
        waitForText("Versão anterior restaurada. 1 conta voltou; nada foi apagado.")
        assertEquals("conta1", f.app.repo.vault.value.accounts.single().label)
        f.scope.cancel()
    }

    @Test
    fun withoutAPreviousVersionTheScreenSaysSoInsteadOfFailing() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        f.app.push(Route.CloudPrevious)
        show(f)
        waitForText("Ainda não há versão anterior: aparece depois do próximo envio.")
        assertFalse(has("Tentar de novo"))
        onNodeWithText("Restaurar esta versão").assertIsNotEnabled()
        f.scope.cancel()
    }

    @Test
    fun aPreviousVersionThatCannotBeOpenedKeepsTheCloudAsIs() = runComposeUiTest {
        val f = cloudWithTwoVersions()
        f.app.push(Route.CloudPrevious)
        f.platform.cloud.failWith = IOException("sem rede")
        show(f)
        waitForText("Não foi possível abrir a versão anterior. A nuvem atual continua igual.")
        onNodeWithText("Tentar de novo").assertIsEnabled()
        capture("cloud-6-15-erro")
        f.scope.cancel()
    }

    @Test
    fun codesListShowsTheWarningAfterThreeDays() = runComposeUiTest {
        val f = Fixture(Route.Codes, platform = FakePlatform(), now = DEC_16)
        runBlocking {
            f.app.repo.add(parsed(1))
            f.app.cloud.activate()
            f.app.repo.setCloud { it?.copy(dirtySince = DEC_13) }
        }
        f.platform.cloud.failWith = IOException("sem rede")
        f.app.cloud.onUnlocked()
        show(f)
        waitForText("Mudanças não salvas na nuvem desde 13 dez.")
        capture("codes-1-1-aviso")

        onNodeWithText("Ver").performClick()
        waitForIdle()
        assertEquals(Route.Cloud, f.app.route.value)
        f.app.pop()
        f.platform.cloud.failWith = null
        f.app.cloud.onUnlocked()
        waitForIdle()
        assertFalse(has("Mudanças não salvas na nuvem desde 13 dez."))
        f.scope.cancel()
    }

    private fun ComposeUiTest.restoreFile(f: Fixture, open: Boolean = true) {
        f.platform.files.toOpen = backup(3)
        if (open) show(f) else f.app.push(Route.Import)
        waitForIdle()
        onNodeWithText("Backup do Klefki").performClick()
        waitForText("Senha do backup")
        onNode(hasFieldLabel("Senha")).performTextInput(PASSWORD)
        onNodeWithText("Abrir").performClick()
        waitForText("Importação concluída")
        onNodeWithText("Ver contas").performClick()
        waitForIdle()
    }

    @Test
    fun afterAFileRestoreTheAppAsksAboutTheCloud() = runComposeUiTest {
        val f = Fixture(Route.Import)
        restoreFile(f)
        waitForText("Guardar na nuvem também?")
        onNodeWithText("O arquivo trouxe 3 contas. Com a nuvem, um celular novo volta só com as 12 palavras, sem depender do arquivo.").assertExists()
        capture("codes-6-5-nuvem")
        onNodeWithText("Criar nuvem").performClick()
        waitForIdle()
        assertEquals(Route.CloudActivate, f.app.route.value)
        assertTrue(f.app.repo.vault.value.settings.cloudAskDismissed)
        f.scope.cancel()
    }

    @Test
    fun dismissingTheQuestionCountsAsNotNow() = runComposeUiTest {
        val f = Fixture(Route.Import)
        restoreFile(f)
        waitForText("Guardar na nuvem também?")
        onNodeWithTag("scrim").performTouchInput { click(Offset(8f, 8f)) }
        waitForIdle()
        assertFalse(has("Guardar na nuvem também?"))
        assertEquals(Route.Codes, f.app.route.value)
        assertTrue(f.app.repo.vault.value.settings.cloudAskDismissed)

        f.scope.cancel()
    }

    @Test
    fun anAnsweredQuestionSurvivesLaterFileRestores() = runComposeUiTest {
        val f = Fixture(Route.Import)
        restoreFile(f)
        waitForText("Guardar na nuvem também?")
        onNodeWithTag("scrim").performTouchInput { click(Offset(8f, 8f)) }
        waitForIdle()
        repeat(2) {
            runBlocking { f.app.repo.vault.value.accounts.forEach { f.app.repo.delete(it.id) } }
            restoreFile(f, open = false)
            assertFalse(has("Guardar na nuvem também?"), "restauração ${it + 2}")
            assertTrue(f.app.repo.vault.value.settings.cloudAskDismissed)
        }
        f.scope.cancel()
    }

    @Test
    fun anAnsweredQuestionIsNotAskedAgain() = runComposeUiTest {
        val f = Fixture(Route.Import)
        runBlocking { f.app.repo.updateSettings { it.copy(cloudAskDismissed = true) } }
        restoreFile(f)
        assertFalse(has("Guardar na nuvem também?"))
        f.scope.cancel()
    }

    @Test
    fun theQuestionIsSkippedWhenTheCloudIsAlreadyOn() = runComposeUiTest {
        val f = Fixture(Route.Import, active = true)
        restoreFile(f)
        assertFalse(has("Guardar na nuvem também?"))
        assertFalse(f.app.repo.vault.value.settings.cloudAskDismissed)
        f.scope.cancel()
    }
}
