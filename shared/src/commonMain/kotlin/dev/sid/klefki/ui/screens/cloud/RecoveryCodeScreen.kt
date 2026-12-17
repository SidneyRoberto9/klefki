package dev.sid.klefki.ui.screens.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.theme.KlefkiColors
import kotlinx.coroutines.CancellationException

private const val TITLE = "Ver código de recuperação"
private const val SUBTITLE = "Confirme que é você para mostrar as 12 palavras."
private const val NO_SCREEN_LOCK = "Configure um bloqueio de tela para ver o código."
private const val FAILED = "Não foi possível abrir o código."

// Ver código de recuperação (frame 6.14): pede a digital (ou o PIN) toda vez, mesmo com o app já aberto, e só então busca as
// palavras; sem a confirmação nada aparece e a tela volta à Nuvem. As palavras só existem na composição desta tela.
@Composable
fun RecoveryCodeScreen(app: AppState) {
    var words by remember { mutableStateOf<List<String>?>(null) }
    BlockCaptures(app)
    LaunchedEffect(Unit) {
        // No Android 26-29 o PIN do aparelho é outra Activity: sem `external`, "Imediatamente" bloquearia o app na volta dela.
        when (val auth = app.external { app.platform.biometric.authenticate(TITLE, SUBTITLE) }) {
            AuthResult.Success -> try {
                words = app.cloud.recoveryWords()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.cloudUi.notice.value = FAILED
                app.pop()
            }
            else -> {
                if (auth == AuthResult.NoDeviceCredential) app.cloudUi.notice.value = NO_SCREEN_LOCK
                app.pop()
            }
        }
    }
    // Enquanto a confirmação do sistema está aberta a tela fica vazia: o que aparece atrás dela é só o fundo.
    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        words?.let {
            TopBar("Código de recuperação", onBack = { app.pop() })
            RecoveryWords(app, it, "Quem tiver estas 12 palavras abre a nuvem. Se alguém viu, gere um código novo.")
        }
    }
}
