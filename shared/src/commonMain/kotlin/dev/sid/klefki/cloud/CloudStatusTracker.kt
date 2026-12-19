package dev.sid.klefki.cloud

import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.vault.Diagnostics
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import kotlinx.io.IOException

private const val WARN_AFTER_SECONDS = 3L * 24 * 3600
private const val UNEXPECTED = "Erro inesperado na nuvem."

/**
 * O que a pessoa vê da nuvem: [status], [vaultGone] e [showWarning]. O motor ([CloudSync]) diz o que aconteceu
 * ([sending], [succeeded], [failed]); aqui se decide o que isso significa e o que fica guardado em [CloudConfig.lastError].
 */
internal class CloudStatusTracker(
    private val repo: VaultRepository,
    scope: CoroutineScope,
    private val clockSeconds: () -> Long,
    private val diagnostics: Diagnostics?,
) {
    private val activity = MutableStateFlow<CloudStatus?>(null)
    private val warning = MutableStateFlow(false)
    private var offlineSince: Long? = null

    /** O servidor respondeu 404 ao cofre ativo e nenhuma sincronização deu certo desde então. */
    val gone = MutableStateFlow(false)

    /** Sending/Offline/Full/Failed desta sessão; sem eles, o que está guardado em [CloudConfig]. */
    val status: StateFlow<CloudStatus> = combine(repo.vault, activity) { v, a -> a ?: settled(v.cloud) }
        .stateIn(scope + Dispatchers.Unconfined, SharingStarted.Eagerly, CloudStatus.Off)

    val vaultGone: StateFlow<Boolean> = gone.asStateFlow()

    val showWarning: StateFlow<Boolean> = warning.asStateFlow()

    fun sending() {
        activity.value = CloudStatus.Sending
    }

    /** Tudo parado: sem envio em andamento, sem falha em memória, sem sinal de cofre sumido. */
    fun reset() {
        activity.value = null
        gone.value = false
        offlineSince = null
    }

    /** Uma volta deu certo: limpa o erro. */
    suspend fun succeeded() {
        offlineSince = null
        // Sem cofre no servidor, uma volta que não falou com ele (nada a enviar) não pode apagar a falha nem mostrar "Salvo".
        if (!gone.value) {
            repo.setCloud { it?.copy(lastError = null) }
            activity.value = null
        }
    }

    suspend fun failed(e: Exception) {
        diagnostics?.record("nuvem", e)
        val (status, message) = when {
            e is CloudException && e.status == 507 -> CloudStatus.Full to "O espaço da nuvem está cheio."
            e is CloudException -> statusMessage(e.status).let { CloudStatus.Failed(it) to it }
            e is CloudSyncError -> e.message.orEmpty().let { CloudStatus.Failed(it) to it }
            // Rede fora e tempo esgotado chegam do Ktor (e do OkHttp) como IOException; o resto é erro de verdade.
            e is IOException -> CloudStatus.Offline(offlineSince ?: clockSeconds()).also { offlineSince = it.since } to "Sem conexão com a nuvem."
            else -> CloudStatus.Failed(UNEXPECTED) to UNEXPECTED
        }
        activity.value = status
        try {
            repo.setCloud { it?.copy(lastError = message) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // O status em memória já mostra a falha.
        }
    }

    fun refreshWarning() {
        val c = repo.vault.value.cloud
        val since = c?.dirtySince
        warning.value = c?.enabled == true && since != null && clockSeconds() - since >= WARN_AFTER_SECONDS
    }

    private fun statusMessage(status: Int) = when (status) {
        401 -> "A nuvem recusou o código deste aparelho."
        404 -> VAULT_GONE_MESSAGE
        413 -> "O cofre ficou grande demais para a nuvem."
        429 -> "Muitos envios seguidos. O app tenta de novo daqui a pouco."
        else -> "A nuvem respondeu com erro (HTTP $status)."
    }

    private fun settled(c: CloudConfig?): CloudStatus = when {
        c == null || !c.enabled -> CloudStatus.Off
        c.lastError != null -> CloudStatus.Failed(c.lastError)
        c.lastOkAt != null -> CloudStatus.Saved(c.lastOkAt)
        else -> CloudStatus.Off
    }
}
