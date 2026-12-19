package dev.sid.klefki.ui.screens.cloud

import dev.sid.klefki.ui.hasFieldLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.cloud.CloudStatus
import dev.sid.klefki.cloud.DEFAULT_CLOUD_SERVER
import dev.sid.klefki.cloud.DELETE_FAILED
import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.PendingDelete
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CompletableDeferred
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

// 52_367 s = 14:32:47 em UTC, a hora do aparelho nos frames.
internal const val NOW = 52_367L

internal class Fixture(start: Route, active: Boolean = false, val platform: FakePlatform = FakePlatform(), now: Long = NOW) {
    /** A hora do aparelho, em segundos; os testes a avançam. */
    var now = now
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val app = AppState(platform, { this.now }, scope, start = Route.Codes)

    init {
        runBlocking {
            app.repo.load()
            if (active) app.cloud.activate()
        }
        app.push(start)
    }

    val cloud get() = app.repo.vault.value.cloud
    val words get() = runBlocking { app.cloud.recoveryWords() }
}

// Barra de status (24dp) e área de gestos (52dp) não existem no Robolectric; os espaçadores fazem a captura bater com o frame.
@Composable
internal fun Phone(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalReduceMotion provides true) {
        KlefkiTheme {
            Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
                Box(Modifier.height(24.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                Box(Modifier.height(52.dp))
            }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.has(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.waitForText(text: String) = waitUntil(timeoutMillis = 30_000) { has(text) }

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class CloudScreensTest {
    private fun ComposeUiTest.show(f: Fixture) {
        setContent { Phone { AppRoutes(f.app) } }
        waitForIdle()
    }

    @Test
    fun settingsShowsTheCloudStatusLine() = runComposeUiTest {
        val f = Fixture(Route.Settings)
        show(f)
        listOf("nuvem", "Nuvem", "Desligada").forEach { onNodeWithText(it).assertExists() }
        runBlocking { f.app.repo.setCloud { CloudConfig("AAAAAAAAAAAAAAAAAAAAAA", DEFAULT_CLOUD_SERVER, lastVersion = 1, lastOkAt = NOW - 120) } }
        waitForIdle()
        onNodeWithText("Salvo há 2 min").assertExists()
        capture("cloud-6-1")
        onNodeWithText("Nuvem").performClick()
        waitForIdle()
        onNodeWithText("Ver código de recuperação").assertExists()
        f.scope.cancel()
    }

    @Test
    fun settingsLineSaysTheSevenStatusesOfTheEngine() = runComposeUiTest {
        val f = Fixture(Route.Settings)
        val on = CloudConfig("AAAAAAAAAAAAAAAAAAAAAA", DEFAULT_CLOUD_SERVER, lastVersion = 1, lastOkAt = NOW - 120)
        val line = { status: CloudStatus -> f.app.cloudUi.settingsLine(on, status) }
        assertEquals("Desligada", f.app.cloudUi.settingsLine(on.copy(enabled = false), CloudStatus.Saved(NOW)))
        assertEquals("Salvo há 2 min", line(CloudStatus.Saved(NOW - 120)))
        assertEquals("Salvo agora", line(CloudStatus.Saved(NOW - 5)))
        assertEquals("Enviando…", line(CloudStatus.Sending))
        assertEquals("Sem conexão desde 01/01 · tenta de novo sozinho", line(CloudStatus.Offline(NOW)))
        assertEquals("Espaço da nuvem cheio · mudanças ficam só aqui", line(CloudStatus.Full))
        assertEquals("Erro inesperado na nuvem.", line(CloudStatus.Failed("Erro inesperado na nuvem.")))
        assertEquals(
            "Não foi possível apagar o cofre antigo. Tentando de novo.",
            line(CloudStatus.Failed("Não foi possível apagar o cofre antigo. Tentando de novo.")),
        )
        f.scope.cancel()
    }

    @Test
    fun activationShowsWordsThenAsksForThreeOfThem() = runComposeUiTest {
        val f = Fixture(Route.Cloud)
        show(f)
        listOf("Cópia do cofre, cifrada", "Só as 12 palavras abrem", "Servidor: relay.naofoibugfoifeature.com.br").forEach { onNodeWithText(it).assertExists() }
        capture("cloud-6-11")
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Já guardei")
        val words = f.words
        assertEquals(12, words.size)
        words.forEach { assertTrue(has(it), "palavra $it") }
        capture("cloud-6-12")
        onNodeWithText("Já guardei").performClick()
        waitForText("Confirmar código")
        val asked = (1..12).filter { has("Palavra $it") }
        assertEquals(3, asked.size)
        capture("cloud-6-13")

        // Uma palavra errada não avança: o erro fica na linha dela e nada vai ao servidor.
        val (a, b, c) = asked
        onNode(hasFieldLabel("Palavra $a")).performTextInput(words[a - 1].dropLast(1) + "x")
        waitForIdle()
        onNodeWithText("Não é a palavra $a. Confira no que você anotou.").assertExists()
        onNodeWithText("Ativar nuvem").assertIsNotEnabled()
        onNode(hasFieldLabel("Palavra $a")).performTextReplacement(words[a - 1])
        onNode(hasFieldLabel("Palavra $b")).performTextInput(words[b - 1])
        onNode(hasFieldLabel("Palavra $c")).performTextInput(" " + words[c - 1].uppercase())
        waitForIdle()
        onNodeWithText("Ativar nuvem").assertIsEnabled()
        assertEquals(0, f.platform.cloud.calls)
        f.scope.cancel()
    }

    @Test
    fun activationShowsNoWordsWithoutBiometricSuccess() = runComposeUiTest {
        val f = Fixture(Route.Cloud)
        show(f)
        f.platform.biometric.result = AuthResult.Canceled
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Ativar nuvem")
        waitForIdle()
        assertEquals("Ativar nuvem", f.platform.biometric.prompts.single().first)
        assertFalse(has("Já guardei"))
        assertEquals(null, f.cloud)

        f.platform.biometric.result = AuthResult.Error("sensor bloqueado")
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Não foi possível confirmar que é você.")
        assertFalse(has("Já guardei"))
        assertEquals(null, f.cloud)

        f.platform.biometric.result = AuthResult.Success
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Já guardei")
        f.scope.cancel()
    }

    @Test
    fun aDeviceWithoutScreenLockStillShowsTheWords() = runComposeUiTest {
        val f = Fixture(Route.Cloud)
        f.platform.biometric.result = AuthResult.NoDeviceCredential
        show(f)
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Já guardei")
        f.words.forEach { assertTrue(has(it), "palavra $it") }
        f.scope.cancel()
    }

    @Test
    fun viewingTheCodeOnADeviceWithoutScreenLockShowsTheWords() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        f.platform.screenSecurity.setBlockScreenshots(false)
        f.platform.biometric.result = AuthResult.NoDeviceCredential
        show(f)
        onNodeWithText("Ver código de recuperação").performClick()
        waitForText("Código de recuperação")
        f.words.forEach { assertTrue(has(it), "palavra $it") }
        f.scope.cancel()
    }

    @Test
    fun regeneratingTheCodeNeedsBiometricSuccess() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        f.platform.screenSecurity.setBlockScreenshots(false)
        show(f)
        val root = f.cloud!!.rootB64

        listOf(AuthResult.Canceled, AuthResult.Error("sensor bloqueado")).forEach {
            f.platform.biometric.result = it
            onNodeWithText("Gerar código novo").performClick()
            waitForText("Gerar código novo?")
            onNodeWithText("Gerar novo").performClick()
            waitForIdle()
            assertEquals(root, f.cloud!!.rootB64)
            assertTrue(f.platform.cloud.deleteCalls.isEmpty())
        }
        waitForText("Não foi possível confirmar que é você.")

        f.platform.biometric.result = AuthResult.NoDeviceCredential
        onNodeWithText("Gerar código novo").performClick()
        waitForText("Gerar código novo?")
        onNodeWithText("Gerar novo").performClick()
        waitForText("Código de recuperação")
        assertNotEquals(root, f.cloud!!.rootB64)
        // Quem acabou de confirmar para gerar o código não confirma de novo só para vê-lo.
        assertEquals(0, f.platform.biometric.prompts.count { it.first == "Ver código de recuperação" })
        f.scope.cancel()
    }

    @Test
    fun disablingTheCloudNeedsBiometricSuccess() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)

        f.platform.biometric.result = AuthResult.Canceled
        onNodeWithText("Desativar nuvem").performClick()
        waitForText("Desativar a nuvem?")
        onNodeWithText("Desativar").performClick()
        waitForIdle()
        assertTrue(f.cloud!!.enabled)
        assertEquals("Desativar nuvem", f.platform.biometric.prompts.single().first)

        f.platform.biometric.result = AuthResult.NoDeviceCredential
        onNodeWithText("Desativar nuvem").performClick()
        waitForText("Desativar a nuvem?")
        onNodeWithText("Desativar").performClick()
        waitForText("Ativar nuvem")
        assertFalse(f.cloud!!.enabled)
        f.scope.cancel()
    }

    @Test
    fun aSystemErrorOnDisablingKeepsTheCloudOnAndSaysWhy() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        f.platform.biometric.result = AuthResult.Error("sensor bloqueado")

        onNodeWithText("Desativar nuvem").performClick()
        waitForText("Desativar a nuvem?")
        onNodeWithText("Desativar").performClick()

        waitForText("Não foi possível confirmar que é você.")
        assertTrue(f.cloud!!.enabled)
        f.scope.cancel()
    }

    @Test
    fun aSystemErrorOnRecreatingLeavesTheServerAloneAndSaysWhy() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        f.platform.cloud.vaults.clear()
        f.app.cloud.onUnlocked()
        waitForText("O cofre não existe mais na nuvem.")
        f.platform.biometric.result = AuthResult.Error("sensor bloqueado")

        onNodeWithText("Criar de novo com este código").performClick()
        waitForText("Criar o cofre de novo?")
        onNodeWithText("Criar de novo").performClick()

        waitForText("Não foi possível confirmar que é você.")
        assertEquals(0, f.platform.cloud.vaults.size)
        f.scope.cancel()
    }

    @Test
    fun recreatingTheVaultNeedsBiometricSuccess() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        f.platform.cloud.vaults.clear()
        f.app.cloud.onUnlocked()
        waitForText("O cofre não existe mais na nuvem.")

        f.platform.biometric.result = AuthResult.Canceled
        onNodeWithText("Criar de novo com este código").performClick()
        waitForText("Criar o cofre de novo?")
        onNodeWithText("Criar de novo").performClick()
        waitForIdle()
        assertEquals(0, f.platform.cloud.vaults.size)
        assertEquals("Criar a nuvem de novo", f.platform.biometric.prompts.single().first)

        f.platform.biometric.result = AuthResult.NoDeviceCredential
        onNodeWithText("Criar de novo com este código").performClick()
        waitForText("Criar o cofre de novo?")
        onNodeWithText("Criar de novo").performClick()
        waitForText("Salvo agora")
        assertEquals(1, f.platform.cloud.vaults.size)
        f.scope.cancel()
    }

    @Test
    fun recreatingFromTheActivationScreenNeedsBiometricSuccess() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        runBlocking { f.app.cloud.disable() }
        f.platform.cloud.vaults.clear()
        show(f)
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Já guardei")
        val words = f.words
        onNodeWithText("Já guardei").performClick()
        waitForText("Confirmar código")
        (1..12).filter { has("Palavra $it") }.forEach { onNode(hasFieldLabel("Palavra $it")).performTextInput(words[it - 1]) }
        waitForIdle()
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Não foi possível ativar. O cofre não existe mais na nuvem.")

        f.platform.biometric.result = AuthResult.Canceled
        onNodeWithText("Criar de novo com este código").performClick()
        waitForText("Criar o cofre de novo?")
        onNodeWithText("Criar de novo").performClick()
        waitForIdle()
        assertEquals(0, f.platform.cloud.vaults.size)
        assertFalse(f.cloud!!.enabled)

        f.platform.biometric.result = AuthResult.Success
        onNodeWithText("Criar de novo com este código").performClick()
        waitForText("Criar o cofre de novo?")
        onNodeWithText("Criar de novo").performClick()
        waitForText("Nuvem ativa. Primeira cópia salva.")
        assertEquals(1, f.platform.cloud.vaults.size)
        f.scope.cancel()
    }

    @Test
    fun reactivatingAfterDisablingAlsoAsksForBiometricsBeforeTheKeptWords() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        val words = f.words
        runBlocking { f.app.cloud.disable() }
        show(f)

        f.platform.biometric.result = AuthResult.Canceled
        onNodeWithText("Ativar nuvem").performClick()
        waitForIdle()
        assertEquals(1, f.platform.biometric.prompts.size)
        words.forEach { assertFalse(has(it), "palavra $it") }
        assertFalse(has("Já guardei"))

        f.platform.biometric.result = AuthResult.Success
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Já guardei")
        words.forEach { assertTrue(has(it), "palavra $it") }
        f.scope.cancel()
    }

    @Test
    fun aFailedPreparationIsToldAndCanBeTriedAgain() = runComposeUiTest {
        val f = Fixture(Route.Cloud)
        f.platform.secureStore.failWrites = true
        show(f)
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Não foi possível preparar a nuvem.")
        assertFalse(has("Já guardei"))

        // Enquanto a nova tentativa espera o disco, a barra do topo continua e o aviso antigo some.
        val gate = CompletableDeferred<Unit>()
        f.platform.secureStore.gate = gate
        f.platform.secureStore.failWrites = false
        onNodeWithText("Tentar de novo").performClick()
        waitForIdle()
        assertTrue(has("Código de recuperação"))
        assertFalse(has("Não foi possível preparar a nuvem."))
        assertFalse(has("Já guardei"))

        gate.complete(Unit)
        waitForText("Já guardei")
        assertFalse(has("Não foi possível preparar a nuvem."))
        f.scope.cancel()
    }

    @Test
    fun activeOnlyAfterTheFirstSuccessfulSend() = runComposeUiTest {
        val f = Fixture(Route.Cloud)
        f.app.push(Route.CloudActivate)
        show(f)
        waitForText("Já guardei")
        val words = f.words
        onNodeWithText("Já guardei").performClick()
        waitForText("Confirmar código")
        (1..12).filter { has("Palavra $it") }.forEach { onNode(hasFieldLabel("Palavra $it")).performTextInput(words[it - 1]) }
        waitForIdle()

        f.platform.cloud.failWith = IOException("sem rede")
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Não foi possível ativar. Sem conexão com o servidor.")
        waitForText("Tentar de novo")
        capture("cloud-6-13-erro")
        assertFalse(f.cloud!!.enabled)
        assertFalse(has("Nuvem ativa. Primeira cópia salva."))
        val root = f.cloud!!.rootB64

        f.platform.cloud.failWith = null
        onNodeWithText("Tentar de novo").performClick()
        waitForText("Nuvem ativa. Primeira cópia salva.")
        assertTrue(f.cloud!!.enabled)
        assertEquals(root, f.cloud!!.rootB64)
        assertEquals(1, f.platform.cloud.vaults.size)
        onNodeWithText("Versão anterior").assertExists()
        onNodeWithText("Ainda não há: aparece depois do próximo envio").assertExists()
        capture("cloud-6-14-ativada")
        f.scope.cancel()
    }

    @Test
    fun viewingTheCodeAsksForBiometrics() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        f.platform.screenSecurity.setBlockScreenshots(false)
        show(f)
        listOf("Ver código de recuperação", "Pede a digital antes de mostrar", "Desativar nuvem").forEach { onNodeWithText(it).assertExists() }
        capture("cloud-6-14")

        f.platform.biometric.result = AuthResult.Canceled
        onNodeWithText("Ver código de recuperação").performClick()
        waitForIdle()
        assertEquals("Ver código de recuperação", f.platform.biometric.prompts.single().first)
        assertFalse(has("Código de recuperação"))
        onNodeWithText("Pede a digital antes de mostrar").assertExists()

        f.platform.biometric.result = AuthResult.Success
        onNodeWithText("Ver código de recuperação").performClick()
        waitForText("Código de recuperação")
        assertEquals(2, f.platform.biometric.prompts.size)
        f.words.forEach { assertTrue(has(it), "palavra $it") }
        assertFalse(has("Já guardei"))
        assertTrue(f.platform.screenSecurity.blocked)
        capture("cloud-6-14-codigo")

        onNodeWithText("Copiar").performClick()
        waitForText("Cuidado com estas palavras")
        assertTrue(f.platform.clipboard.copied.isEmpty(), "nada é copiado antes do aviso")
        capture("cloud-6-14-aviso")
        onNodeWithText("Cancelar").performClick()
        waitForIdle()
        assertTrue(f.platform.clipboard.copied.isEmpty())
        onNodeWithText("Salvar arquivo").performClick()
        waitForText("Cuidado com estas palavras")
        assertTrue(f.platform.files.saved.isEmpty(), "nada é salvo antes do aviso")
        onNodeWithText("Cancelar").performClick()
        waitForIdle()
        onNodeWithText("Copiar").performClick()
        waitForText("Cuidado com estas palavras")
        onNodeWithText("Entendi").performClick()
        waitForIdle()
        assertEquals(f.words.joinToString(" "), f.platform.clipboard.copied.single())
        onNodeWithText("Salvar arquivo").performClick()
        waitForText("Salvo")
        val (name, _, bytes) = f.platform.files.saved.single()
        assertEquals("klefki-codigo-de-recuperacao.txt", name)
        assertTrue(bytes.decodeToString().contains(f.words.first()))
        f.scope.cancel()
    }

    @Test
    fun disableAndRegenerateAskForConfirmation() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        val root = f.cloud!!.rootB64

        onNodeWithText("Desativar nuvem").performClick()
        waitForText("Desativar a nuvem?")
        capture("cloud-6-14-desativar")
        onNodeWithText("Cancelar").performClick()
        waitForIdle()
        assertTrue(f.cloud!!.enabled)
        assertFalse(has("Desativar a nuvem?"))

        onNodeWithText("Gerar código novo").performClick()
        waitForText("Gerar código novo?")
        capture("cloud-6-14-gerar")
        onNodeWithText("Cancelar").performClick()
        waitForIdle()
        assertEquals(root, f.cloud!!.rootB64)
        assertEquals(1, f.platform.cloud.vaults.size)

        onNodeWithText("Gerar código novo").performClick()
        waitForText("Gerar código novo?")
        onNodeWithText("Gerar novo").performClick()
        waitForText("Código de recuperação")
        assertNotEquals(root, f.cloud!!.rootB64)
        assertEquals(1, f.platform.cloud.vaults.size)
        assertEquals(1, f.platform.cloud.deleteCalls.size)
        onNodeWithContentDescription("Voltar").performClick()
        waitForIdle()

        onNodeWithText("Desativar nuvem").performClick()
        waitForText("Desativar a nuvem?")
        onNodeWithText("Desativar").performClick()
        waitForText("Ativar nuvem")
        assertFalse(f.cloud!!.enabled)
        f.scope.cancel()
    }

    @Test
    fun aFailedDisableShowsAMessageAndKeepsTheCloudOn() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        f.platform.secureStore.failWrites = true
        onNodeWithText("Desativar nuvem").performClick()
        waitForText("Desativar a nuvem?")
        onNodeWithText("Desativar").performClick()
        waitForText("Não foi possível desativar a nuvem. Tente de novo.")
        assertTrue(f.cloud!!.enabled)
        onNodeWithText("Desativar nuvem").assertExists()
        f.scope.cancel()
    }

    @Test
    fun theRecreateButtonShowsOnlyWhenTheVaultIsGoneAndRecreatesIt() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        f.platform.cloud.failWith = IllegalStateException("bug")
        f.app.cloud.onUnlocked()
        waitForText("Erro inesperado na nuvem.")
        assertFalse(has("Criar de novo com este código"))

        f.platform.cloud.failWith = null
        f.platform.cloud.vaults.clear()
        f.app.cloud.onUnlocked()
        waitForText("O cofre não existe mais na nuvem.")
        onNodeWithText("Criar de novo com este código").assertExists()

        onNodeWithText("Criar de novo com este código").performClick()
        waitForText("Criar o cofre de novo?")
        assertTrue(has("O cofre deste código não existe mais na nuvem. Se você gerou um código novo em outro celular, use aquele: este pode ter vazado."))
        onNodeWithText("Cancelar").performClick()
        waitForIdle()
        assertFalse(has("Criar o cofre de novo?"))
        assertEquals(0, f.platform.cloud.vaults.size)

        onNodeWithText("Criar de novo com este código").performClick()
        waitForText("Criar o cofre de novo?")
        onNodeWithText("Criar de novo").performClick()
        waitForText("Salvo agora")
        assertFalse(has("Criar de novo com este código"))
        assertEquals(1, f.platform.cloud.vaults.size)
        assertEquals(1, f.cloud!!.lastVersion)
        f.scope.cancel()
    }

    @Test
    fun aFailedRecreateIsShownAndTheButtonStaysUntilASyncSucceeds() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        f.platform.cloud.vaults.clear()
        f.app.cloud.onUnlocked()
        waitForText("O cofre não existe mais na nuvem.")

        f.platform.cloud.failWith = IOException("sem rede")
        onNodeWithText("Criar de novo com este código").performClick()
        waitForText("Criar o cofre de novo?")
        onNodeWithText("Criar de novo").performClick()
        waitForText("Não foi possível criar a nuvem de novo. Sem conexão com o servidor.")
        onNodeWithText("Criar de novo com este código").assertExists()

        // Um envio que dá certo depois (aqui, por fora da tela) tira o aviso de falha.
        f.platform.cloud.failWith = null
        runBlocking { f.app.cloud.recreate() }
        waitForText("Salvo agora")
        assertFalse(has("Não foi possível criar a nuvem de novo. Sem conexão com o servidor."))
        assertFalse(has("Criar de novo com este código"))
        f.scope.cancel()
    }

    @Test
    fun activatingAgainOnAMissingVaultOffersToRecreateIt() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        runBlocking { f.app.cloud.disable() }
        f.platform.cloud.vaults.clear()
        show(f)
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Já guardei")
        val words = f.words
        onNodeWithText("Já guardei").performClick()
        waitForText("Confirmar código")
        (1..12).filter { has("Palavra $it") }.forEach { onNode(hasFieldLabel("Palavra $it")).performTextInput(words[it - 1]) }
        waitForIdle()
        onNodeWithText("Ativar nuvem").performClick()
        waitForText("Não foi possível ativar. O cofre não existe mais na nuvem.")
        onNodeWithText("Criar de novo com este código").assertExists()

        onNodeWithText("Criar de novo com este código").performClick()
        waitForText("Criar o cofre de novo?")
        onNodeWithText("Criar de novo").performClick()
        waitForText("Nuvem ativa. Primeira cópia salva.")
        assertTrue(f.cloud!!.enabled)
        assertEquals(1, f.platform.cloud.vaults.size)
        assertEquals(words, f.words)
        f.scope.cancel()
    }

    @Test
    fun theSavedAgoTextKeepsUpWithTheClockWhileTheScreenIsOpen() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        waitForText("Salvo agora")

        f.now += 120
        mainClock.advanceTimeBy(60_000)
        waitForText("Salvo há 2 min")
        f.scope.cancel()
    }

    @Test
    fun theSettingsLineKeepsUpWithTheClockToo() = runComposeUiTest {
        val f = Fixture(Route.Settings, active = true)
        show(f)
        waitForText("Salvo agora")

        f.now += 180
        mainClock.advanceTimeBy(60_000)
        waitForText("Salvo há 3 min")
        f.scope.cancel()
    }

    @Test
    fun theRedBannerShowsOnlyWhenTheDeleteOfTheOldVaultFailed() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        val banner = "Não foi possível apagar o cofre antigo. Tentando de novo. Até lá, as palavras antigas ainda abrem a cópia antiga."
        val pending = PendingDelete(DEFAULT_CLOUD_SERVER, "AAAAAAAAAAAAAAAAAAAAAA", "t")
        runBlocking { f.app.repo.setCloud { it!!.copy(pendingDeletes = listOf(pending)) } }
        waitForIdle()
        assertFalse(has(banner))

        runBlocking { f.app.repo.setCloud { it!!.copy(lastError = DELETE_FAILED) } }
        waitForText(banner)
        f.scope.cancel()
    }

    @Test
    fun onlyAFailedDeleteOfTheOldVaultStillShowsSaved() {
        val state = CloudState(FakePlatform()) { NOW }
        val pending = PendingDelete(DEFAULT_CLOUD_SERVER, "AAAAAAAAAAAAAAAAAAAAAA", "t")
        val on = CloudConfig("AAAAAAAAAAAAAAAAAAAAAA", DEFAULT_CLOUD_SERVER, lastVersion = 2, lastOkAt = NOW - 120, pendingDeletes = listOf(pending))
        val tooBig = CloudStatus.Failed("O cofre ficou grande demais para a nuvem.")
        assertEquals(StatusRow("Falha ao enviar", "O cofre ficou grande demais para a nuvem.", ok = false), state.statusRow(on.copy(lastError = tooBig.message), tooBig))

        val deleteFailed = CloudStatus.Failed(DELETE_FAILED)
        val row = state.statusRow(on.copy(lastError = DELETE_FAILED), deleteFailed)
        assertEquals("Salvo há 2 min", row.title)
        assertTrue(row.ok)
    }

    @Test
    fun generatingANewCodeBlocksTheActionsAndStillShowsTheWordsAfterLeaving() = runComposeUiTest {
        val f = Fixture(Route.Cloud, active = true)
        show(f)
        val gate = CompletableDeferred<Unit>()
        f.platform.cloud.deleteGate = gate

        onNodeWithText("Gerar código novo").performClick()
        waitForText("Gerar código novo?")
        onNodeWithText("Gerar novo").performClick()
        waitForIdle()
        onNodeWithText("Gerar código novo").assertIsNotEnabled()
        onNodeWithText("Ver código de recuperação").assertIsNotEnabled()

        onNodeWithContentDescription("Voltar").performClick()
        waitForIdle()
        gate.complete(Unit)
        waitForText("Código de recuperação")
        f.words.forEach { assertTrue(has(it), "palavra $it") }
        f.scope.cancel()
    }
}
