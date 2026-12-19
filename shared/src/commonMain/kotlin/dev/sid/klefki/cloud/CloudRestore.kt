package dev.sid.klefki.cloud

import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.shared
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.time.Duration

/**
 * A restauração de [CloudSync.restore]: baixa o cofre do código, funde com o local e liga a nuvem com ele. Fica fora do
 * motor só para o arquivo não crescer; usa o que o motor expõe aos arquivos do pacote (lock, `synced`, `seen`, agendamento).
 */
internal suspend fun CloudSync.restoreFromWords(words: List<String>): RestoreResult {
    val root = RecoveryCode.decode(RecoveryCode.parse(words.joinToString(" ")))
    val result = guarded {
        val before = repo.vault.value.cloud
        // O servidor guardado vale; sem nuvem neste aparelho, o padrão.
        val server = before?.server ?: DEFAULT_CLOUD_SERVER
        val keys = crypto.keys(root)
        val r = client.get(server, keys.vaultId, keys.writeToken)
            ?: throw CloudSyncError(NO_VAULT_MESSAGE)
        tracker.gone.value = false
        val remote = openRemote(crypto, keys, r)
        val cloud = CloudConfig(
            b64u.encode(root), server, lastVersion = r.version, lastOkAt = clockSeconds(),
            // Voltar para um código cujo cofre esperava ser apagado: ele passa a ser o ativo e sai da lista.
            pendingDeletes = before?.pendingDeletes.orEmpty().filter { it.vaultId != keys.vaultId },
        )
        // Bloquear o app cancela esta corrotina: antes de aplicar nada muda; a partir daqui o cofre, o vínculo e a marca de
        // pendente entram numa gravação só, e nada fica pela metade nem depois do bloqueio.
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            if (repo.writable) {
                repo.applyMerged { v ->
                    val merged = VaultMerge.merge(v, remote, clockSeconds())
                    merged.copy(cloud = if (VaultMerge.differs(merged, remote)) cloud.copy(dirtySince = clockSeconds()) else cloud)
                }
            } else {
                repo.restore(remote, cloud) // cofre ilegível: não há o que fundir
            }
            synced = remote.shared()
            seen = repo.vault.value
        }
        val n = repo.vault.value.accounts.size
        if (before.switchesTo(root)) RestoreResult.SwitchedVault(n) else RestoreResult.Restored(n)
    }
    schedule(Duration.ZERO)
    return result
}
