package dev.sid.klefki

import dev.sid.klefki.ui.hasFieldLabel
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.platform.PickedFile
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.ui.screens.backup.waitForText
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.time.TimeSource
import kotlin.test.assertTrue

// O app inteiro, pela casca de verdade (App), só com a Platform trocada: o que as telas fazem uma a uma, aqui encadeado.
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class AppFlowTest {
    @Test
    fun unlockAddCopyEditExportDeleteAndImportItBack() = runComposeUiTest {
        val platform = FakePlatform()
        setContent { App(platform, reduceMotion = true, timeSource = TimeSource.Monotonic) }

        // Abrir -> desbloquear (biometria falsa) -> lista vazia.
        waitForText("Nenhuma conta ainda")
        assertEquals(1, platform.biometric.prompts.size)

        // Adicionar por chave -> o código aparece.
        onAllNodesWithText("Adicionar conta").onFirst().performClick()
        waitForText("Digitar chave")
        onNodeWithText("Digitar chave").performClick()
        waitForText("Salvar conta")
        onNode(hasFieldLabel("Serviço")).performTextInput("GitHub")
        onNode(hasFieldLabel("Conta")).performTextInput("sid")
        onNode(hasFieldLabel("Segredo")).performTextInput("JBSWY3DPEHPK3PXP")
        onNodeWithText("Salvar conta").performClick()
        waitForText("GitHub")
        assertEquals(1, onAllNodesWithTag("account-row").fetchSemanticsNodes().size)

        // Copiar: seis dígitos na área de transferência, marcados como sensíveis pela Platform.
        onNodeWithText("GitHub").performClick()
        // Perto da virada do período a cópia espera até 3 s pelo próximo código.
        waitUntil(timeoutMillis = 5_000) { platform.clipboard.copied.isNotEmpty() }
        assertTrue(Regex("\\d{6}").matches(platform.clipboard.copied.single()))

        // Editar o apelido.
        onAllNodesWithTag("account-row").onFirst().performTouchInput { longClick() }
        waitForText("Editar")
        onNodeWithText("Editar").performClick()
        waitForText("Editar conta")
        onNode(hasFieldLabel("Apelido")).performTextInput("Pessoal")
        onNodeWithText("Salvar").performClick()
        waitForText("Pessoal · sid")

        // Exportar o backup pelos Ajustes.
        onNodeWithContentDescription("Ajustes").performClick()
        waitForText("Exportar backup")
        onNodeWithText("Exportar backup").performClick()
        waitForText("Confirmar senha")
        onNode(hasFieldLabel("Senha")).performTextInput(PASSWORD)
        onNode(hasFieldLabel("Confirmar senha")).performTextInput(PASSWORD)
        onNodeWithText("Exportar 1 conta").performClick()
        waitForText("Backup salvo")
        val file = platform.files.saved.single()

        // Voltar à lista e apagar a conta.
        onNodeWithText("Concluir").performClick()
        waitForText("Ajustes")
        onNodeWithContentDescription("Voltar").performClick()
        waitForText("Pessoal · sid")
        onAllNodesWithTag("account-row").onFirst().performTouchInput { longClick() }
        waitForText("Excluir")
        onNodeWithText("Excluir").performClick()
        waitForText("Excluir GitHub?")
        onNodeWithText("Excluir").performClick()
        waitForText("Nenhuma conta ainda")

        // Importar o backup: a conta excluída está na lixeira (o cofre não está vazio), então vai pela prévia e a conta volta.
        platform.files.toOpen = PickedFile(file.first, file.third)
        onNodeWithText("Importar backup").performClick()
        waitForText("Backup do Klefki")
        onNodeWithText("Backup do Klefki").performClick()
        waitForText("Senha do backup")
        onNode(hasFieldLabel("Senha")).performTextInput(PASSWORD)
        onNodeWithText("Abrir").performClick()
        waitForText("Importar 1 conta")
        onNodeWithText("Importar 1 conta").performClick()
        waitForText("Importação concluída")
        onNodeWithText("Ver contas").performClick()
        waitForText("Pessoal · sid")
    }

    private companion object {
        const val PASSWORD = "uma-senha-longa-1"
    }
}
