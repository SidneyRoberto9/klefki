package dev.sid.klefki.ui.screens.cloud

import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private const val WORDS_TITLE = "Ver código de recuperação"
private const val WORDS_SUBTITLE = "Confirme que é você para mostrar as 12 palavras."
private const val WORDS_FAILED = "Não foi possível abrir o código."
private const val FILE_FAILED = "Não foi possível salvar o arquivo."

/** O resultado de gravar o arquivo com as 12 palavras. */
sealed interface CodeFile {
    /** [notice]: "Salvo como …". */
    data class Saved(val notice: String) : CodeFile

    /** A pessoa fechou o seletor de arquivos. */
    data object Cancelled : CodeFile

    data class Failed(val notice: String) : CodeFile
}

/**
 * As ações da nuvem que a pessoa dispara em Ajustes › Nuvem: gerar código novo, criar de novo, desativar, ver o código e
 * salvá-lo. Rodam no escopo do app, não no da tela: sair da tela no meio não cancela uma troca de código nem uma
 * desativação. As falhas ficam em [failure], que a tela só mostra.
 */
class CloudActions(private val app: AppState, private val scope: CoroutineScope) {
    private val _regenerating = MutableStateFlow(false)

    /** "Gerar código novo" em andamento; as telas desligam as ações da nuvem enquanto isso. */
    val regenerating: StateFlow<Boolean> get() = _regenerating

    private val _recreating = MutableStateFlow(false)

    /** "Criar de novo com este código" em andamento. */
    val recreating: StateFlow<Boolean> get() = _recreating

    private val _failure = MutableStateFlow<String?>(null)

    /** Por que a última ação falhou, para a tela Nuvem; sai quando a tela sai, ou quando um envio dá certo. */
    val failure: StateFlow<String?> get() = _failure

    // A confirmação que acabou de autorizar "Gerar código novo" vale para mostrar o código dele, uma vez só.
    private var codeConfirmed = false

    fun clearFailure() {
        _failure.value = null
    }

    /** true uma única vez depois de [regenerate]: a tela do código não pede a digital de novo. */
    fun consumeCodeConfirmation(): Boolean = codeConfirmed.also { codeConfirmed = false }

    /** Bloquear o app: esquece o que sobrou das ações. */
    fun reset() {
        codeConfirmed = false
        _failure.value = null
    }

    /**
     * Gera o código novo: a troca de raiz não pode acabar sem que as palavras novas apareçam, mesmo que a pessoa saia da
     * tela no meio. Ao terminar abre o código; a falha vai para [failure].
     */
    fun regenerate() {
        if (!_regenerating.compareAndSet(false, true)) return
        _failure.value = null
        scope.launch {
            try {
                if (!app.confirmCloudAction("Gerar código novo", "Confirme que é você para trocar o código de recuperação.")) return@launch
                app.cloud.regenerate()
                codeConfirmed = true
                app.push(Route.CloudCode)
                // Bloqueado no meio, o push é recusado: a marca ficaria para o próximo "Ver código" depois do desbloqueio.
                if (app.stack.value.last() != Route.CloudCode) codeConfirmed = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failure.value = "Não foi possível gerar o código novo. ${app.cloudUi.reason(e)} O código antigo continua valendo."
            } finally {
                _regenerating.value = false
            }
        }
    }

    /** Cria o cofre de novo no código ativo, depois de a pessoa confirmar. */
    fun recreate() {
        if (!_recreating.compareAndSet(false, true)) return
        _failure.value = null
        scope.launch {
            try {
                if (!app.confirmCloudAction("Criar a nuvem de novo", "Confirme que é você para criar a nuvem de novo.")) return@launch
                app.cloud.recreate()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failure.value = "Não foi possível criar a nuvem de novo. ${app.cloudUi.reason(e)}"
            } finally {
                _recreating.value = false
            }
        }
    }

    /** Para de enviar, depois de a pessoa confirmar. O cofre fica no servidor. */
    fun disable() {
        _failure.value = null
        scope.launch {
            try {
                if (!app.confirmCloudAction("Desativar nuvem", "Confirme que é você para desativar a nuvem.")) return@launch
                app.cloud.disable()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failure.value = "Não foi possível desativar a nuvem. Tente de novo."
            }
        }
    }

    /**
     * As 12 palavras, depois da digital (ou do PIN) toda vez, mesmo com o app já aberto; null quando a pessoa não confirmou ou
     * a leitura falhou (aí o motivo vai para o recado da tela Nuvem). Quem chama as guarda só na composição da tela.
     */
    suspend fun revealWords(): List<String>? {
        // No Android 26-29 o PIN do aparelho é outra Activity: o `external` de `confirmCloudAction` evita bloquear o app na volta dela.
        if (!consumeCodeConfirmation() && !app.confirmCloudAction(WORDS_TITLE, WORDS_SUBTITLE)) return null
        return try {
            app.cloud.recoveryWords()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.cloudUi.showNotice(WORDS_FAILED)
            null
        }
    }

    /** Grava [words] num arquivo pelo mesmo seletor do backup. */
    suspend fun saveWords(words: List<String>): CodeFile = try {
        // O seletor de arquivos tira o app de vista: sem `external`, "Imediatamente" bloquearia na volta.
        val done = app.external { app.platform.files.save(CODE_FILE, CODE_MIME, app.cloudUi.fileText(words).encodeToByteArray()) }
        if (done) CodeFile.Saved("Salvo como $CODE_FILE") else CodeFile.Cancelled
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        CodeFile.Failed(FILE_FAILED)
    }
}
