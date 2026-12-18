package dev.sid.klefki.ui.screens.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import dev.sid.klefki.cloud.CloudException
import dev.sid.klefki.cloud.RecoveryCode
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.components.Banner
import dev.sid.klefki.ui.components.BannerTone
import dev.sid.klefki.ui.components.Button
import dev.sid.klefki.ui.components.ButtonState
import dev.sid.klefki.ui.components.ButtonTone
import dev.sid.klefki.ui.components.ButtonWidth
import dev.sid.klefki.ui.components.IconName
import dev.sid.klefki.ui.components.ProgressBar
import dev.sid.klefki.ui.components.TextField
import dev.sid.klefki.ui.components.TextFieldState
import dev.sid.klefki.ui.components.TopBar
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiSpacing
import dev.sid.klefki.ui.theme.KlefkiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val AUTH_TITLE = "Ativar nuvem"
private const val AUTH_SUBTITLE = "Confirme que é você para mostrar as 12 palavras."
private const val NO_SCREEN_LOCK = "Configure um bloqueio de tela para ativar a nuvem."
private const val INTRO = "Digite as palavras pedidas, do jeito que anotou. Assim você sabe que o código guardado está certo antes de precisar dele."

// Ativar a nuvem (frames 6.12 e 6.13): mostra as 12 palavras, pede 3 delas (sorteadas) e só então envia a primeira cópia.
// Uma palavra errada não avança: o botão fica desligado e o erro aparece na linha dela. A nuvem só liga com o envio
// bem-sucedido; se falhar, ela continua desligada e o código é o mesmo na próxima tentativa. Ao ligar, volta à Nuvem
// com o recado "Nuvem ativa".
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ActivateCloudScreen(app: AppState) {
    var words by remember { mutableStateOf<List<String>?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    BlockCaptures(app)
    LaunchedEffect(attempt) {
        failed = false
        try {
            // As palavras (novas ou as da raiz guardada ao desativar) só saem depois da confirmação, como em "Ver código".
            val auth = app.external { app.platform.biometric.authenticate(AUTH_TITLE, AUTH_SUBTITLE) }
            if (auth != AuthResult.Success) {
                if (auth == AuthResult.NoDeviceCredential) app.cloudUi.notice.value = NO_SCREEN_LOCK
                app.pop()
                return@LaunchedEffect
            }
            words = app.cloud.prepare()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    // Voltar na confirmação volta às palavras; enviando, não volta (cancelar o envio no meio não ajuda ninguém).
    BackHandler(enabled = sending || confirming) { if (!sending) confirming = false }
    val list = words
    Column(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
        if (list == null) {
            TopBar("Código de recuperação", onBack = { app.pop() })
            if (failed) {
                Box(Modifier.weight(1f).padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2)) {
                    Banner("Não foi possível preparar a nuvem.", tone = BannerTone.Danger)
                }
                Footer { Button("Tentar de novo", { attempt++ }, width = ButtonWidth.Full, icon = IconName.Refresh) }
            } else {
                ProgressBar(null, Modifier.padding(horizontal = KlefkiSpacing.s4))
            }
            return@Column
        }
        if (confirming) {
            Confirm(app, list, sending, onSending = { sending = it }, onBack = { confirming = false })
        } else {
            TopBar("Código de recuperação", onBack = { app.pop() })
            RecoveryWords(app, list, "Guarde as 12 palavras, na ordem, fora deste celular. São a única forma de abrir a nuvem em outro aparelho.") {
                Footer { Button("Já guardei", { confirming = true }, width = ButtonWidth.Full) }
            }
        }
    }
}

@Composable
private fun Confirm(
    app: AppState,
    words: List<String>,
    sending: Boolean,
    onSending: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val asked = remember { app.cloudUi.askedPositions() }
    val typed = remember { mutableStateMapOf<Int, String>() }
    var error by remember { mutableStateOf<String?>(null) }
    var gone by remember { mutableStateOf(false) }
    var confirmRecreate by remember { mutableStateOf(false) }
    fun typedWord(n: Int) = RecoveryCode.parse(typed[n].orEmpty()).joinToString(" ")
    fun wrong(n: Int) = typedWord(n).let { it.isNotEmpty() && !words[n - 1].startsWith(it) }
    val allRight = asked.all { typedWord(it) == words[it - 1] }

    fun send(action: suspend () -> Unit) {
        scope.launch {
            onSending(true)
            error = null
            try {
                action()
                app.cloudUi.notice.value = "Nuvem ativa. Primeira cópia salva."
                app.popTo(Route.Cloud)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gone = gone || (e is CloudException && e.status == 404)
                error = "Não foi possível ativar. ${app.cloudUi.reason(e)}"
            } finally {
                onSending(false)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar("Confirmar código", onBack = { if (!sending) onBack() })
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = KlefkiSpacing.s4, end = KlefkiSpacing.s4, top = KlefkiSpacing.s2, bottom = KlefkiSpacing.s4),
                verticalArrangement = Arrangement.spacedBy(KlefkiSpacing.s5),
            ) {
                val failure = error
                if (failure != null) {
                    Banner(failure, tone = BannerTone.Danger)
                } else {
                    BasicText(INTRO, style = KlefkiType.sm.copy(color = KlefkiColors.inkDim))
                }
                asked.forEachIndexed { i, n ->
                    val bad = wrong(n) && !sending
                    TextField(
                        typed[n].orEmpty(),
                        { typed[n] = it },
                        "Palavra $n",
                        state = if (sending) TextFieldState.Disabled else if (bad) TextFieldState.Error else TextFieldState.Rest,
                        helper = if (bad) "Não é a palavra $n. Confira no que você anotou." else "",
                        imeAction = if (i == asked.lastIndex) ImeAction.Done else ImeAction.Next,
                    )
                }
            }
            Footer {
                BasicText(
                    when {
                        sending -> "Enviando a primeira cópia cifrada…"
                        error != null -> "A nuvem continua desligada. O código é o mesmo na próxima tentativa."
                        else -> "A nuvem só fica ativa depois do primeiro envio."
                    },
                    Modifier.fillMaxWidth(),
                    style = KlefkiType.xs.copy(color = KlefkiColors.inkFaint, textAlign = TextAlign.Center),
                )
                Button(
                    when {
                        sending -> "Ativando"
                        error != null -> "Tentar de novo"
                        else -> "Ativar nuvem"
                    },
                    { send { app.cloud.activate() } },
                    width = ButtonWidth.Full,
                    state = if (sending) ButtonState.Loading else if (allRight) ButtonState.Rest else ButtonState.Disabled,
                    icon = if (error != null) IconName.Refresh else IconName.Cloud,
                )
                if (gone) {
                    Button(
                        "Criar de novo com este código",
                        { confirmRecreate = true },
                        tone = ButtonTone.Secondary,
                        state = if (sending) ButtonState.Disabled else ButtonState.Rest,
                        width = ButtonWidth.Full,
                    )
                }
            }
        }
        if (confirmRecreate) {
            RecreateDialog(
                onConfirm = {
                    confirmRecreate = false
                    send { app.cloud.recreate() }
                },
                onDismiss = { confirmRecreate = false },
            )
        }
    }
}
