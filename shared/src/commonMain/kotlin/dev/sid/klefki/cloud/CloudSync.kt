package dev.sid.klefki.cloud

import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.PendingDelete
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.shared
import dev.sid.klefki.model.syncable
import dev.sid.klefki.vault.Diagnostics
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val DEBOUNCE = 2.seconds
private val BACKOFF = listOf(5.seconds, 30.seconds, 2.minutes, 10.minutes)
private const val CONFLICT_RETRIES = 3
private const val RETURN_INTERVAL = 60L
private val PERMANENT = setOf(401, 404, 413)

/**
 * Sincroniza o cofre com a nuvem em segundo plano: envia 2 s depois de cada mudança do conteúdo sincronizável, busca e
 * funde a versão da nuvem a cada [onUnlocked] e num `409`. Todo o trabalho de rede roda em [outer], limitado a um fio; a lista nunca espera.
 * As funções suspensas (para as telas) lançam a falha depois de mostrá-la em [status]. [clockSeconds] em segundos.
 */
class CloudSync(
    internal val repo: VaultRepository,
    internal val client: CloudClient,
    internal val crypto: CloudCrypto = CloudCrypto,
    outer: CoroutineScope,
    internal val clockSeconds: () -> Long,
    diagnostics: Diagnostics? = null,
) {
    // O estado simples abaixo (synced, seen, failures, pending) só é tocado com no máximo uma tarefa por vez, qualquer que seja o
    // dispatcher de [outer]. O [mutex] ordena o trabalho de rede; isto cobre o resto (observador do cofre, agendamento).
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope: CoroutineScope = (outer.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher)
        // Dispatchers.Unconfined recusa (roda onde for chamado, sem pool): fica como está.
        ?.let { d -> runCatching { d.limitedParallelism(1) }.getOrNull() }?.let { outer + it } ?: outer

    private val mutex = Mutex()
    internal val tracker = CloudStatusTracker(repo, scope, clockSeconds, diagnostics)
    private val versions = CloudVersions(repo, client, crypto, clockSeconds)
    private var pending: Job? = null
    private var failures = 0

    /** O conteúdo compartilhado ([shared]) da versão `lastVersion` da nuvem, quando este aparelho o conhece (só em memória). */
    internal var synced: Vault? = null

    /**
     * O último cofre que o observador comparou. Ativar, restaurar e gerar código novo o avançam: o StateFlow junta
     * emissões, e uma edição logo depois delas chegaria junto com a troca de nuvem e não contaria como edição.
     */
    internal var seen: Vault? = null

    /** O que a linha "Nuvem" de Ajustes mostra: Sending/Offline/Full/Failed desta sessão; sem eles, o que está guardado em [CloudConfig]. */
    val status: StateFlow<CloudStatus> = tracker.status

    /**
     * O servidor respondeu 404 ao cofre ativo e nenhuma sincronização deu certo desde então: a tela oferece [recreate],
     * nunca o app sozinho. Uma falha de rede ou de servidor depois disso não apaga o sinal.
     */
    val vaultGone: StateFlow<Boolean> = tracker.vaultGone

    /** Nuvem ativa com mudança pendente há 3 dias ou mais. */
    val showWarning: StateFlow<Boolean> = tracker.showWarning

    init {
        scope.launch {
            repo.vault.collect { v ->
                val p = seen
                seen = v
                if (p != null && isEdit(p, v)) onEdit(v)
            }
        }
    }

    /** Liga a nuvem (reaproveita a raiz guardada, se houver) e devolve as 12 palavras. Só fica ativa depois do envio. */
    suspend fun activate(): List<String> = guarded {
        val current = repo.vault.value.cloud
        if (current?.enabled == true) return@guarded RecoveryCode.encode(rootOf(current))
        val c = current ?: CloudConfig(b64u.encode(crypto.newRoot()), DEFAULT_CLOUD_SERVER, enabled = false)
        if (current == null) repo.setCloud { c }
        upload(c.copy(enabled = true))
        seen = repo.vault.value
        RecoveryCode.encode(rootOf(c))
    }

    /**
     * As 12 palavras antes do primeiro envio (a tela as mostra e confere antes de [activate]): guarda uma raiz nova, ainda
     * desligada, se não houver uma, e devolve as palavras dela. Não fala com o servidor; [activate] reaproveita a mesma raiz.
     */
    suspend fun prepare(): List<String> = mutex.withLock {
        val c = repo.vault.value.cloud
            ?: CloudConfig(b64u.encode(crypto.newRoot()), DEFAULT_CLOUD_SERVER, enabled = false).also { n -> repo.setCloud { n } }
        RecoveryCode.encode(rootOf(c))
    }

    /** Desliga sem tocar no servidor; a raiz fica guardada para [activate] usar as mesmas palavras. */
    suspend fun disable() = mutex.withLock {
        pending?.cancel()
        pending = null
        repo.setCloud { it?.copy(enabled = false) }
        synced = null
        tracker.reset()
        failures = 0
        tracker.refreshWarning()
    }

    /**
     * Baixa o cofre das [words] (digitadas como vierem), funde com o local e liga a nuvem com ele. Erros de
     * [RecoveryCode] saem antes de qualquer pedido. O envio do resultado da fusão segue em segundo plano. Ver `CloudRestore.kt`.
     */
    suspend fun restore(words: List<String>): RestoreResult = restoreFromWords(words)

    /**
     * Cria um cofre novo com o conteúdo atual e apaga o antigo. O apagamento fica guardado em
     * [CloudConfig.pendingDeletes] junto com a troca de raiz: se falhar (ou for cancelado), o novo vale, [status] mostra
     * a falha e o app tenta de novo depois de cada envio e a cada [onUnlocked] até o servidor responder 204 ou 404.
     */
    suspend fun regenerate(): List<String> {
        val root = guarded {
            val old = cloudOf(repo)
            val keys = keysOf(old)
            val root = crypto.newRoot()
            synced = null
            val oldVault = PendingDelete(old.server, keys.vaultId, keys.deleteToken)
            upload(CloudConfig(b64u.encode(root), old.server, pendingDeletes = old.pendingDeletes + oldVault))
            seen = repo.vault.value
            root
        }
        attempt { deletePendingLocked() }
        return RecoveryCode.encode(root)
    }

    /**
     * Para o código ativo cujo cofre sumiu do servidor (404): volta à versão 0 e envia o conteúdo atual com `If-Match: 0`,
     * e o relay cria o cofre de novo na mesma raiz. Só a pessoa pede; o app nunca recria sozinho (outro aparelho pode
     * tê-lo apagado de propósito).
     */
    suspend fun recreate() = guarded {
        val c = cloudOf(repo)
        synced = null
        upload(c.copy(enabled = true, lastVersion = 0))
        seen = repo.vault.value
    }

    suspend fun recoveryWords(): List<String> = RecoveryCode.encode(rootOf(cloudOf(repo)))

    suspend fun versions(): List<VersionInfo> = versions.list()

    suspend fun openVersion(n: Int): Vault = versions.open(n)

    /** Traz de volta o que a versão [n] tinha, sem apagar o que nasceu depois; o envio segue como qualquer mudança. */
    suspend fun restoreVersion(n: Int) = versions.restore(n)

    /** Volta ao app com a lista no topo: puxa a nuvem no máximo uma vez por [RETURN_INTERVAL] s; o desbloqueio real usa [onUnlocked]. */
    fun onReturned() {
        val now = clockSeconds()
        val last = lastReturnPull
        if (last != null && now - last in 0 until RETURN_INTERVAL) return
        lastReturnPull = now
        onUnlocked()
    }

    private var lastReturnPull: Long? = null

    /** Busca a nuvem, funde se outro aparelho escreveu e envia o que estiver pendente. */
    fun onUnlocked() {
        tracker.refreshWarning()
        if (repo.vault.value.cloud?.enabled != true) return
        scope.launch {
            attempt {
                pullLocked()
                pushLocked()
                deletePendingLocked()
            }
        }
    }

    /** A rede voltou (o sistema avisou): não espera o fim do back-off para enviar o que ficou pendente. */
    fun onConnected() = onUnlocked()

    // Só mudança do conteúdo compartilhado com a mesma nuvem ativa antes e depois: carregar o cofre, ligar a nuvem,
    // trocar de código, gravar status, abrir ou fechar grupo e anotar o último backup não contam.
    private fun isEdit(p: Vault, v: Vault): Boolean {
        val c = v.cloud ?: return false
        val pc = p.cloud ?: return false
        if (!c.enabled || !pc.enabled || c.rootB64 != pc.rootB64) return false
        return VaultMerge.differs(v, p) && synced?.let { VaultMerge.differs(v, it) } != false
    }

    private suspend fun onEdit(v: Vault) {
        if (v.cloud?.dirtySince == null) {
            try {
                repo.setCloud { it?.copy(dirtySince = it.dirtySince ?: clockSeconds()) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Só a marca de pendente não foi gravada; o envio segue.
            }
        }
        tracker.refreshWarning()
        schedule(DEBOUNCE)
    }

    internal fun schedule(wait: Duration) {
        pending?.cancel()
        pending = scope.launch {
            delay(wait)
            pending = null
            attempt {
                pushLocked()
                deletePendingLocked()
            }
        }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            guarded(block)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 401, 404, 413 e formato mais novo não passam sozinhos: a próxima edição, [onUnlocked] ou [recreate] tenta de novo.
            if ((e is CloudException && e.status in PERMANENT) || e is CloudFormatTooNew) return
            failures++
            if (repo.vault.value.cloud?.enabled == true) schedule(BACKOFF[minOf(failures, BACKOFF.size) - 1])
        }
    }

    /** Roda [block] sob o lock; sucesso limpa o erro, falha vai para [status] e para `lastError` e é relançada. */
    internal suspend fun <T> guarded(block: suspend () -> T): T {
        try {
            val result = mutex.withLock {
                try {
                    block()
                } catch (e: CloudException) {
                    // Dentro do lock: uma falha atrasada não acende o sinal depois de um [recreate] que deu certo.
                    if (e.status == 404) tracker.gone.value = true
                    throw e
                }
            }
            failures = 0
            tracker.succeeded()
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            tracker.failed(e)
            throw e
        } finally {
            tracker.refreshWarning()
        }
    }

    private suspend fun pullLocked() {
        val c = repo.vault.value.cloud?.takeIf { it.enabled } ?: return
        val keys = keysOf(c)
        val r = client.get(c.server, keys.vaultId, keys.writeToken) ?: throw CloudException(404)
        tracker.gone.value = false
        if (r.version > c.lastVersion) {
            mergeRemote(c, keys, r)
        } else if (synced == null && r.version == c.lastVersion) {
            // Depois de reabrir o app, a versão que este aparelho já tem vira a base: pendente sem mudança real não envia.
            synced = openRemote(crypto, keys, r).shared()
        }
    }

    private suspend fun pushLocked() {
        val v = repo.vault.value
        val c = v.cloud?.takeIf { it.enabled } ?: return
        val base = synced
        if ((base != null && !VaultMerge.differs(v, base)) || (base == null && c.dirtySince == null)) {
            if (c.dirtySince != null) repo.setCloud { it?.copy(dirtySince = null) }
            return
        }
        upload(c)
    }

    /** Envia o conteúdo atual como `lastVersion + 1` (o AAD amarra essa versão); num `409` busca, funde e reenvia. */
    private suspend fun upload(c: CloudConfig) {
        tracker.sending()
        val keys = keysOf(c)
        var base = c.lastVersion
        repeat(CONFLICT_RETRIES + 1) {
            val sent = repo.vault.value.syncable()
            val content = sent.shared()
            val blob = crypto.seal(keys, base + 1, VaultCodec.encode(sent))
            val version = try {
                client.put(c.server, keys.vaultId, keys.writeToken, base, blob, keys.deleteToken.takeIf { base == 0 })
            } catch (e: CloudException) {
                if (e.status != 409) throw e
                val r = client.get(c.server, keys.vaultId, keys.writeToken) ?: throw CloudException(404)
                tracker.gone.value = false
                mergeRemote(c, keys, r)
                base = r.version
                return@repeat
            }
            tracker.gone.value = false
            val now = clockSeconds()
            synced = content
            repo.applyMerged { v ->
                val dirty = if (!VaultMerge.differs(v, content)) null else v.cloud?.dirtySince ?: now
                v.copy(cloud = c.copy(lastVersion = version, lastOkAt = now, dirtySince = dirty, lastError = null))
            }
            // Uma edição chegou depois do selo: vai no próximo envio.
            if (repo.vault.value.cloud?.dirtySince != null) schedule(DEBOUNCE)
            return
        }
        throw CloudSyncError("Outro aparelho está salvando ao mesmo tempo. O app tenta de novo daqui a pouco.")
    }

    private suspend fun deletePendingLocked() {
        val c = repo.vault.value.cloud ?: return
        val active = keysOf(c).vaultId
        for (p in c.pendingDeletes) {
            // Nunca apaga o cofre em uso: a entrada só sai da lista.
            if (p.vaultId == active) {
                repo.setCloud { it?.copy(pendingDeletes = it.pendingDeletes - p) }
                continue
            }
            try {
                client.delete(p.server, p.vaultId, p.deleteToken)
            } catch (e: CloudException) {
                if (e.status != 404) throw CloudSyncError(DELETE_FAILED)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw CloudSyncError(DELETE_FAILED)
            }
            repo.setCloud { it?.copy(pendingDeletes = it.pendingDeletes - p) }
        }
    }

    private suspend fun mergeRemote(c: CloudConfig, keys: CloudKeys, r: Remote) {
        val remote = openRemote(crypto, keys, r)
        repo.applyMerged { v ->
            val cloud = v.cloud?.takeIf { it.rootB64 == c.rootB64 }?.copy(lastVersion = r.version) ?: v.cloud
            VaultMerge.merge(v, remote, clockSeconds()).copy(cloud = cloud)
        }
        synced = remote.shared()
    }

    internal suspend fun keysOf(c: CloudConfig) = crypto.keys(rootOf(c))
}
