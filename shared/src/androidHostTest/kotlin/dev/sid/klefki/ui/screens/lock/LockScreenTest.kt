package dev.sid.klefki.ui.screens.lock

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.testing.FakeBiometric
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

// Barra de status (24dp) e área de gestos (52dp) não existem no Robolectric; os espaçadores fazem a captura bater com o frame.
@Composable
private fun Phone(content: @Composable () -> Unit) {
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

private class Fixture(
    result: AuthResult = AuthResult.Success,
    store: FakeSecureStore = FakeSecureStore(),
    val visible: MutableStateFlow<Boolean> = MutableStateFlow(true),
    hold: Boolean = false,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val platform = FakePlatform(biometric = FakeBiometric(result), secureStore = store)
    val app = AppState(platform, { 12L }, scope, visible = visible)

    init {
        platform.biometric.hold = hold
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class LockScreenTest {
    @Test
    fun appearingPromptsOnceAndDrawsOnlyWhatSitsBehindTheSystemSheet() = runComposeUiTest {
        val f = Fixture(hold = true)
        setContent { Phone { LockScreen(f.app) } }
        waitForIdle()
        assertEquals(1, f.platform.biometric.prompts.size)
        capture("lock-2-1")
        onNodeWithText("Klefki").assertExists()
        onNodeWithText("Desbloqueie para ver os códigos").assertExists()
        onNodeWithContentDescription("Códigos bloqueados").assertExists()
        f.scope.cancel()
    }

    @Test
    fun doesNotPromptWhileTheAppIsNotVisible() = runComposeUiTest {
        val f = Fixture(visible = MutableStateFlow(false))
        setContent { Phone { LockScreen(f.app) } }
        waitForIdle()
        assertEquals(0, f.platform.biometric.prompts.size)
        f.visible.value = true
        waitForIdle()
        assertEquals(1, f.platform.biometric.prompts.size)
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun canceledShowsUnlockButtonThatPromptsAgain() = runComposeUiTest {
        val f = Fixture(AuthResult.Canceled)
        setContent { Phone { LockScreen(f.app) } }
        waitForIdle()
        capture("lock-2-2-canceled")
        f.platform.biometric.result = AuthResult.Success
        onNodeWithText("Desbloquear").performClick()
        waitForIdle()
        assertEquals(2, f.platform.biometric.prompts.size)
        assertEquals(listOf(Route.Codes), f.app.stack.value)
        f.scope.cancel()
    }

    @Test
    fun noDeviceCredentialOffersSettingsAndContinue() = runComposeUiTest {
        val f = Fixture(AuthResult.NoDeviceCredential)
        setContent { Phone { LockScreen(f.app) } }
        waitForIdle()
        onNodeWithText("Defina um bloqueio de tela no Android para proteger os códigos. Sem ele, qualquer pessoa com o aparelho vê os códigos.").assertExists()
        capture("lock-2-2-no-credential")
        onNodeWithText("Abrir ajustes de segurança").performClick()
        assertEquals(1, f.platform.biometric.settingsOpened)
        onNodeWithText("Continuar sem bloqueio").performClick()
        waitForIdle()
        assertEquals(listOf(Route.Codes), f.app.stack.value)
        f.scope.cancel()
    }

    @Test
    fun errorShowsTheMessageWithTryAgain() = runComposeUiTest {
        val f = Fixture(AuthResult.Error("Sensor ocupado"))
        setContent { Phone { LockScreen(f.app) } }
        waitForIdle()
        onNodeWithText("Sensor ocupado").assertExists()
        capture("lock-error")
        f.platform.biometric.result = AuthResult.Success
        onNodeWithText("Tentar de novo").performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        f.scope.cancel()
    }

    @Test
    fun corruptVaultShowsTheDangerBannerAndImportButton() = runComposeUiTest {
        val garbage = "isto não é json".encodeToByteArray()
        val f = Fixture(store = FakeSecureStore(garbage))
        setContent { Phone { LockScreen(f.app) } }
        waitForIdle()
        onNodeWithText("Não foi possível abrir as contas deste aparelho. Nada foi apagado.").assertExists()
        onNodeWithText("Tentar de novo").assertExists()
        capture("lock-corrupt")
        onNodeWithText("Importar backup").performClick()
        assertEquals(Route.Import, f.app.route.value)
        assertEquals(0, f.platform.secureStore.writes)
        f.scope.cancel()
    }

    @Test
    fun aReadFailureSaysToTryAgainAndTryAgainOpens() = runComposeUiTest {
        val store = FakeSecureStore().apply { readError = Exception("Keystore indisponível") }
        val f = Fixture(store = store)
        setContent { Phone { LockScreen(f.app) } }
        waitForIdle()
        onNodeWithText("Não foi possível ler as contas agora. Tente de novo em instantes. Nada foi apagado.").assertExists()
        onNodeWithText("Importar backup").assertExists()
        capture("lock-unavailable")

        store.readError = null
        onNodeWithText("Tentar de novo").performClick()
        waitForIdle()
        assertEquals(Route.Codes, f.app.route.value)
        assertEquals(0, f.platform.secureStore.writes)
        f.scope.cancel()
    }

    @Test
    fun aVaultFromANewerAppSaysToUpdateAndOffersNoReplacement() = runComposeUiTest {
        val f = Fixture(store = FakeSecureStore("""{"version":3,"pinned":["a1"]}""".encodeToByteArray()))
        setContent { Phone { LockScreen(f.app) } }
        waitForIdle()
        onNodeWithText("Atualize o app para abrir as contas deste aparelho. Elas foram salvas por uma versão mais nova do Klefki. Nada foi apagado.").assertExists()
        onNodeWithText("Importar backup").assertDoesNotExist()
        capture("lock-unsupported-version")
        assertEquals(0, f.platform.secureStore.writes)
        f.scope.cancel()
    }
}
