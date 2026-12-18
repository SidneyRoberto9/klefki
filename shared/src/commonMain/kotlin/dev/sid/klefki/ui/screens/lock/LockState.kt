package dev.sid.klefki.ui.screens.lock

import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.vault.LoadResult
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** O que a tela de bloqueio mostra. [Prompting] = a folha do sistema está (ou vai estar) aberta; a tela só desenha o fundo. */
sealed interface LockUi {
    data object Prompting : LockUi
    data object Canceled : LockUi
    data object NoCredential : LockUi
    data class Failed(val message: String) : LockUi
    data object Unavailable : LockUi
    data object Corrupt : LockUi
    data object UnsupportedVersion : LockUi
}

private const val TITLE = "Desbloquear Klefki"
private const val SUBTITLE = "Use a digital ou o PIN do aparelho"

/**
 * Desbloqueio: a biometria / PIN do aparelho abre o cofre. O cofre só é lido depois (é aqui que `repo.load()` roda),
 * então um arquivo ilegível aparece como [LockUi.Corrupt] (ou [LockUi.Unavailable], se a leitura falhou de um jeito
 * que pode passar) sem nunca ser gravado. [onOpen] troca a pilha por Códigos; [retry] lê de novo; [onImport] leva para a
 * tela de importar backup (o `.totp` ou as 12 palavras da nuvem). Um cofre gravado por um app mais novo vira
 * [LockUi.UnsupportedVersion]: só "Atualize o app", sem oferecer substituir o arquivo.
 */
class LockState(
    private val repo: VaultRepository,
    private val platform: Platform,
    private val scope: CoroutineScope,
    private val onOpen: () -> Unit,
    private val onImport: () -> Unit,
) {
    private val _ui = MutableStateFlow<LockUi>(LockUi.Prompting)
    val ui: StateFlow<LockUi> = _ui

    private var job: Job? = null

    /** Há uma autenticação em andamento (a folha do sistema está aberta). */
    val prompting: Boolean get() = job?.isActive == true

    /** Pede a biometria. Toques repetidos com o prompt aberto não abrem outro. */
    fun unlock() {
        if (job?.isActive == true) return
        _ui.value = LockUi.Prompting
        job = scope.launch {
            when (val result = platform.biometric.authenticate(TITLE, SUBTITLE)) {
                AuthResult.Success -> open()
                AuthResult.Canceled -> _ui.value = LockUi.Canceled
                AuthResult.NoDeviceCredential -> _ui.value = LockUi.NoCredential
                is AuthResult.Error -> _ui.value = LockUi.Failed(result.message)
            }
        }
    }

    /**
     * Prompt automático: uma vez quando a tela aparece e ao voltar do segundo plano (o bloqueio volta o estado para
     * [LockUi.Prompting]). Sem bloqueio de tela ([LockUi.NoCredential]) tenta de novo a cada volta ao app, para achar o
     * bloqueio que o usuário acabou de definir nos ajustes. Depois de cancelar ou falhar espera o toque, sem laço.
     */
    fun autoPrompt() {
        if (_ui.value == LockUi.Prompting || _ui.value == LockUi.NoCredential) unlock()
    }

    fun openSecuritySettings() = platform.biometric.openSecuritySettings()

    /** Aparelho sem bloqueio de tela: abre os códigos sem autenticar. */
    fun continueWithoutLock() {
        if (_ui.value != LockUi.NoCredential || prompting) return
        job = scope.launch { open() }
    }

    fun importBackup() = onImport()

    /** "Tentar de novo" em [LockUi.Unavailable] e [LockUi.Corrupt]: lê o cofre de novo, sem pedir a biometria outra vez. */
    fun retry() {
        if ((_ui.value != LockUi.Unavailable && _ui.value != LockUi.Corrupt) || prompting) return
        job = scope.launch { open() }
    }

    /** O app foi para o segundo plano: derruba o prompt aberto e volta ao estado inicial. */
    internal fun reset() {
        job?.cancel()
        job = null
        _ui.value = LockUi.Prompting
    }

    private suspend fun open() {
        val blocked = when (repo.load()) {
            LoadResult.Unavailable -> LockUi.Unavailable
            LoadResult.Corrupt -> LockUi.Corrupt
            LoadResult.UnsupportedVersion -> LockUi.UnsupportedVersion
            LoadResult.Ok, LoadResult.Empty -> null
        }
        if (blocked != null) {
            _ui.value = blocked
            return
        }
        // FLAG_SECURE nasce ligado; aqui o ajuste do usuário passa a valer, uma vez por desbloqueio.
        platform.screenSecurity.setBlockScreenshots(repo.vault.value.settings.blockScreenshots)
        onOpen()
    }
}
