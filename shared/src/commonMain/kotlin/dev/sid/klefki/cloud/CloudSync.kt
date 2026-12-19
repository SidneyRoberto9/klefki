package dev.sid.klefki.cloud

import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.PendingDelete
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.shared
import dev.sid.klefki.model.syncable
import dev.sid.klefki.vault.Diagnostics
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.vault.VaultError
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlin.coroutines.ContinuationInterceptor
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** O que a linha "Nuvem" de Ajustes mostra. Tempos em segundos. */
sealed interface CloudStatus {
    data object Off : CloudStatus
    data object Sending : CloudStatus
    data class Saved(val at: Long) : CloudStatus
    data class Offline(val since: Long) : CloudStatus
    data object Full : CloudStatus
    data class Failed(val message: String) : CloudStatus
}

sealed interface RestoreResult {
    /** [accounts]: quantas contas o cofre tem depois da fusão. */
    data class Restored(val accounts: Int) : RestoreResult

    /** O aparelho sincronizava com outro código; agora usa este (o cofre antigo fica no servidor). */
    data class SwitchedVault(val accounts: Int) : RestoreResult
}

/**
 * Restaurar o código de [root] troca a nuvem em que este aparelho salva? Só quando ele já salva em outro código. Uma raiz
 * só preparada (nunca enviada, nunca ligada) não é "outro código": este aparelho não sincronizava com ela. A tela
 * pergunta antes de baixar e [CloudSync.restore] devolve `SwitchedVault` pela mesma regra.
 */
fun CloudConfig?.switchesTo(root: ByteArray): Boolean {
    val neverSent = this != null && !enabled && lastVersion == 0
    return this != null && !neverSent && rootB64 != b64u.encode(root)
}

/** A versão anterior à [current]: a mais nova abaixo dela, ou null quando a nuvem não guarda nenhuma. Uma regra para todas as telas. */
fun previousVersion(versions: List<VersionInfo>, current: Int): VersionInfo? = versions.filter { it.version < current }.maxByOrNull { it.version }

/** Falha da nuvem com uma mensagem para a pessoa. */
open class CloudSyncError(message: String) : Exception(message)

/** A cópia da nuvem é de um formato mais novo que este app lê; só atualizar o app resolve, então não há nova tentativa por tempo. */
class CloudFormatTooNew : CloudSyncError("Esta cópia foi salva por uma versão mais nova do Klefki. Atualize o app para abri-la.")

private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
private val DEBOUNCE = 2.seconds
private val BACKOFF = listOf(5.seconds, 30.seconds, 2.minutes, 10.minutes)
private const val WARN_AFTER_SECONDS = 3L * 24 * 3600
private const val CONFLICT_RETRIES = 3
private const val RETURN_INTERVAL = 60L
private val PERMANENT = setOf(401, 404, 413)
/** O texto de [CloudSyncError] quando o código não tem cofre no servidor; as telas o reconhecem por ele. */
internal const val NO_VAULT_MESSAGE = "Não há cofre na nuvem com este código."
/** O texto de [CloudStatus.Failed] quando o servidor responde 404 ao cofre ativo. */
internal const val VAULT_GONE_MESSAGE = "O cofre não existe mais na nuvem."
private const val CANNOT_OPEN = "Não foi possível abrir a cópia da nuvem com este código."
private const val UNEXPECTED = "Erro inesperado na nuvem."
internal const val DELETE_FAILED = "Não foi possível apagar o cofre antigo. Tentando de novo."

/**
 * Sincroniza o cofre com a nuvem em segundo plano: envia 2 s depois de cada mudança do conteúdo sincronizável, busca e
 * funde a versão da nuvem a cada [onUnlocked] e num `409`. Todo o trabalho de rede roda em [scope]; a lista nunca espera.
 * As funções suspensas (para as telas) lançam a falha depois de mostrá-la em [status]. [clockSeconds] em segundos.
 */
class CloudSync(
    private val repo: VaultRepository,
    private val client: CloudClient,
    private val crypto: CloudCrypto = CloudCrypto,
    scope: CoroutineScope,
    private val clockSeconds: () -> Long,
    private val diagnostics: Diagnostics? = null,
) {
    // O estado simples abaixo (synced, seen, failures, pending) só é tocado com no máximo uma tarefa por vez, qualquer que seja o
    // dispatcher de [scope]. O [mutex] ordena o trabalho de rede; isto cobre o resto (observador do cofre, agendamento).
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope: CoroutineScope = (scope.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher)
        // Dispatchers.Unconfined recusa (roda onde for chamado, sem pool): fica como está.
        ?.let { d -> runCatching { d.limitedParallelism(1) }.getOrNull() }?.let { scope + it } ?: scope

    private val mutex = Mutex()
    private val activity = MutableStateFlow<CloudStatus?>(null)
    private val warning = MutableStateFlow(false)
    private val gone = MutableStateFlow(false)
    private var pending: Job? = null
    private var failures = 0
    private var offlineSince: Long? = null

    /** O conteúdo compartilhado ([shared]) da versão `lastVersion` da nuvem, quando este aparelho o conhece (só em memória). */
    private var synced: Vault? = null

    /**
     * O último cofre que o observador comparou. Ativar, restaurar e gerar código novo o avançam: o StateFlow junta
     * emissões, e uma edição logo depois delas chegaria junto com a troca de nuvem e não contaria como edição.
     */
    private var seen: Vault? = null

    /** Sending/Offline/Full/Failed desta sessão; sem eles, o que está guardado em [CloudConfig]. */
    val status: StateFlow<CloudStatus> = combine(repo.vault, activity) { v, a -> a ?: settled(v.cloud) }
        .stateIn(scope + Dispatchers.Unconfined, SharingStarted.Eagerly, CloudStatus.Off)

    /**
     * O servidor respondeu 404 ao cofre ativo e nenhuma sincronização deu certo desde então: a tela oferece [recreate],
     * nunca o app sozinho. Uma falha de rede ou de servidor depois disso não apaga o sinal.
     */
    val vaultGone: StateFlow<Boolean> = gone.asStateFlow()

    /** Nuvem ativa com mudança pendente há 3 dias ou mais. */
    val showWarning: StateFlow<Boolean> = warning.asStateFlow()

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
        activity.value = null
        gone.value = false
        failures = 0
        offlineSince = null
        refreshWarning()
    }

    /**
     * Baixa o cofre das [words] (digitadas como vierem), funde com o local e liga a nuvem com ele. Erros de
     * [RecoveryCode] saem antes de qualquer pedido. O envio do resultado da fusão segue em segundo plano.
     */
    suspend fun restore(words: List<String>): RestoreResult {
        val root = RecoveryCode.decode(RecoveryCode.parse(words.joinToString(" ")))
        val result = guarded {
            val before = repo.vault.value.cloud
            // O servidor guardado vale; sem nuvem neste aparelho, o padrão.
            val server = before?.server ?: DEFAULT_CLOUD_SERVER
            val keys = crypto.keys(root)
            val r = client.get(server, keys.vaultId, keys.writeToken)
                ?: throw CloudSyncError(NO_VAULT_MESSAGE)
            gone.value = false
            val remote = open(keys, r)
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

    /**
     * Cria um cofre novo com o conteúdo atual e apaga o antigo. O apagamento fica guardado em
     * [CloudConfig.pendingDeletes] junto com a troca de raiz: se falhar (ou for cancelado), o novo vale, [status] mostra
     * a falha e o app tenta de novo depois de cada envio e a cada [onUnlocked] até o servidor responder 204 ou 404.
     */
    suspend fun regenerate(): List<String> {
        val root = guarded {
            val old = cloud()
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
        val c = cloud()
        synced = null
        upload(c.copy(enabled = true, lastVersion = 0))
        seen = repo.vault.value
    }

    suspend fun recoveryWords(): List<String> = RecoveryCode.encode(rootOf(cloud()))

    suspend fun versions(): List<VersionInfo> {
        val c = cloud()
        val keys = keysOf(c)
        return client.versions(c.server, keys.vaultId, keys.writeToken)
    }

    suspend fun openVersion(n: Int): Vault {
        val c = cloud()
        val keys = keysOf(c)
        val r = client.version(c.server, keys.vaultId, keys.writeToken, n) ?: throw CloudSyncError("Essa versão não existe mais na nuvem.")
        return open(keys, r)
    }

    /** Traz de volta o que a versão [n] tinha, sem apagar o que nasceu depois; o envio segue como qualquer mudança. */
    suspend fun restoreVersion(n: Int) {
        val old = openVersion(n)
        repo.applyMerged { VaultMerge.restoreVersion(it, old, clockSeconds()) }
    }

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
        refreshWarning()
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
        refreshWarning()
        schedule(DEBOUNCE)
    }

    private fun schedule(wait: Duration) {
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
    private suspend fun <T> guarded(block: suspend () -> T): T {
        try {
            val result = mutex.withLock {
                try {
                    block()
                } catch (e: CloudException) {
                    // Dentro do lock: uma falha atrasada não acende o sinal depois de um [recreate] que deu certo.
                    if (e.status == 404) gone.value = true
                    throw e
                }
            }
            failures = 0
            offlineSince = null
            // Sem cofre no servidor, uma volta que não falou com ele (nada a enviar) não pode apagar a falha nem mostrar "Salvo".
            if (!gone.value) {
                repo.setCloud { it?.copy(lastError = null) }
                activity.value = null
            }
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(e)
            throw e
        } finally {
            refreshWarning()
        }
    }

    private suspend fun failed(e: Exception) {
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

    private fun refreshWarning() {
        val c = repo.vault.value.cloud
        val since = c?.dirtySince
        warning.value = c?.enabled == true && since != null && clockSeconds() - since >= WARN_AFTER_SECONDS
    }

    private suspend fun pullLocked() {
        val c = repo.vault.value.cloud?.takeIf { it.enabled } ?: return
        val keys = keysOf(c)
        val r = client.get(c.server, keys.vaultId, keys.writeToken) ?: throw CloudException(404)
        gone.value = false
        if (r.version > c.lastVersion) {
            mergeRemote(c, keys, r)
        } else if (synced == null && r.version == c.lastVersion) {
            // Depois de reabrir o app, a versão que este aparelho já tem vira a base: pendente sem mudança real não envia.
            synced = open(keys, r).shared()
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
        activity.value = CloudStatus.Sending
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
                gone.value = false
                mergeRemote(c, keys, r)
                base = r.version
                return@repeat
            }
            gone.value = false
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
        val remote = open(keys, r)
        repo.applyMerged { v ->
            val cloud = v.cloud?.takeIf { it.rootB64 == c.rootB64 }?.copy(lastVersion = r.version) ?: v.cloud
            VaultMerge.merge(v, remote, clockSeconds()).copy(cloud = cloud)
        }
        synced = remote.shared()
    }

    private suspend fun open(keys: CloudKeys, r: Remote): Vault {
        val plain = try {
            crypto.open(keys, r.version, r.blob)
        } catch (e: CancellationException) {
            throw e
        } catch (_: NewerEnvelope) {
            throw CloudFormatTooNew()
        } catch (_: Exception) {
            throw CloudSyncError(CANNOT_OPEN)
        }
        val decoded = VaultCodec.decode(plain)
        decoded.getOrNull()?.let { return it }
        // VaultCodec reads `version` before the strict decode, so a newer vault with unknown fields still lands here.
        if (decoded.exceptionOrNull() is VaultError.UnsupportedVersion) throw CloudFormatTooNew()
        throw CloudSyncError(CANNOT_OPEN)
    }

    private fun cloud(): CloudConfig = repo.vault.value.cloud ?: throw CloudSyncError("A nuvem não está ativa.")

    private fun rootOf(c: CloudConfig) = b64u.decode(c.rootB64)

    private suspend fun keysOf(c: CloudConfig) = crypto.keys(rootOf(c))
}
