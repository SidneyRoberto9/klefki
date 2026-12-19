package dev.sid.klefki.ui.screens.request

import dev.sid.klefki.model.Account
import dev.sid.klefki.pairing.DomainMatch
import dev.sid.klefki.pairing.PendingRequest
import dev.sid.klefki.pairing.RequestHandler
import dev.sid.klefki.pairing.SendResult
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** O que a folha "Pedido do computador" mostra (frames 8.1 a 8.5). */
sealed interface RequestUi {
    val req: PendingRequest
}

/** Um site novo com uma só conta: o endereço e a conta, e um toque para enviar (sem frame; parte do layout do 8.1). */
data class Confirm(override val req: PendingRequest, val account: Account) : RequestUi

/** Frame 8.1. */
data class Sending(override val req: PendingRequest, val account: Account) : RequestUi

/** Frame 8.2. */
data class Sent(override val req: PendingRequest) : RequestUi

/** O envio falhou (repasse fora do ar): a mesma conta, com "Tentar de novo". */
data class SendFailed(override val req: PendingRequest, val account: Account) : RequestUi

/** Frame 8.3: [accounts] na ordem da lista, [lastUsedId] a escolha lembrada para o site (marcada), se estiver nela. */
data class Pick(override val req: PendingRequest, val accounts: List<Account>, val lastUsedId: String?) : RequestUi

/** Frame 8.4. [canChoose]: há alguma conta no cofre para escolher "mesmo assim". */
data class NoMatch(override val req: PendingRequest, val canChoose: Boolean) : RequestUi

/** Frame 8.5. */
data class Expired(override val req: PendingRequest) : RequestUi

/** v2: o computador desfez o pareamento (ele já saiu da lista); só um aviso, nada volta para ele. */
data class Revoked(override val req: PendingRequest) : RequestUi

private const val SENT_MILLIS = 1_200L
private const val MINUTE = 60_000L

/**
 * O pedido de código de um computador, depois de desbloquear. [check] busca os pedidos (sem travar a lista) e abre a folha
 * para o mais recente: [onOpen] devolve false quando a lista não está no topo (o pedido é largado, expira sozinho);
 * [onClose] fecha a folha; [sentMillis] é quanto "Enviado" fica antes de fechar. [now] é em milissegundos, como o `ts` do protocolo.
 *
 * Envio automático só com a origem já confirmada antes (a escolha lembrada é a única conta possível) e em `https://`:
 * a correspondência usa só o primeiro rótulo do domínio, então `github.xyz` casaria com a conta do GitHub, e o domínio
 * registrável junta inquilinos de hospedagem compartilhada (`*.fly.dev`). A escolha é chaveada pela origem exata
 * (esquema, host e porta); sem a confirmação do usuário para aquela origem, o código nunca sai sozinho.
 */
class RequestState(
    private val repo: VaultRepository,
    private val handler: RequestHandler,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onOpen: () -> Boolean = { true },
    private val onClose: () -> Unit = {},
    private val sentMillis: Long = SENT_MILLIS,
) {
    private val _ui = MutableStateFlow<RequestUi?>(null)
    val ui: StateFlow<RequestUi?> = _ui.asStateFlow()

    /** "agora" ou "há 2 min": o tempo desde o pedido, fixado quando a folha abre. */
    var ago: String = ""
        private set

    private var job: Job? = null
    private var closeJob: Job? = null

    /** Busca os pedidos pendentes e abre a folha para o mais recente. Sem computador pareado não chama o repasse. */
    fun check() {
        if (_ui.value != null || repo.vault.value.computers.isEmpty()) return
        job?.cancel()
        job = scope.launch {
            val found = handler.pending()
            // Um pedido vivo antes do aviso de pareamento desfeito, e este antes de um pedido expirado.
            val live = found.filter { !it.revoked }
            val req = live.filter { !it.expired }.maxByOrNull { it.msg.ts }
                ?: found.firstOrNull { it.revoked }
                ?: live.maxByOrNull { it.msg.ts }
                ?: return@launch
            open(req)
        }
    }

    private fun open(req: PendingRequest) {
        val vault = repo.vault.value
        val list = req.candidates
        val remembered = list.firstOrNull { it.id == vault.siteChoices[DomainMatch.choiceKey(req.computer.channel, req.msg.o)] }
        val next: RequestUi = when {
            req.revoked -> Revoked(req)
            req.expired -> Expired(req)
            list.isEmpty() -> NoMatch(req, vault.accounts.isNotEmpty())
            list.size > 1 -> Pick(req, list, remembered?.id)
            remembered != null && req.msg.o.startsWith("https://") -> Sending(req, remembered)
            else -> Confirm(req, list.single())
        }
        val millisAgo = now() - req.msg.ts
        ago = if (millisAgo < MINUTE) "agora" else "há ${millisAgo / MINUTE} min"
        _ui.value = next
        if (!onOpen()) {
            _ui.value = null
            return
        }
        when (next) {
            is Expired -> scope.launch { rejectQuietly(req, "expired") }
            is Sending -> send(next.req, next.account)
            else -> Unit
        }
    }

    /** Toque numa conta (o "Enviar" do site novo, uma linha da lista ou "Tentar de novo"): envia e lembra a escolha para o site. */
    fun choose(account: Account) {
        val current = _ui.value ?: return
        if (current is Sending || current is Sent || current is Expired || current is NoMatch || current is Revoked) return
        send(current.req, account)
    }

    /** "Escolher conta mesmo assim" (frame 8.4): todas as contas do cofre, nenhuma marcada. */
    fun chooseAnyAccount() {
        val current = _ui.value as? NoMatch ?: return
        val accounts = repo.vault.value.accounts
        if (accounts.isNotEmpty()) _ui.value = Pick(current.req, accounts, null)
    }

    private fun send(req: PendingRequest, account: Account) {
        job?.cancel()
        job = scope.launch {
            if (!handler.isValid(req.msg.ts, now())) {
                _ui.value = Expired(req)
                // Fora de [job]: fechar o aviso na hora não cancela a resposta.
                scope.launch { rejectQuietly(req, "expired") }
                return@launch
            }
            _ui.value = Sending(req, account)
            when (handler.send(req, account)) {
                SendResult.Sent -> {
                    remember(req, account)
                    _ui.value = Sent(req)
                    closeJob = scope.launch {
                        delay(sentMillis)
                        close()
                    }
                }
                is SendResult.Failed -> _ui.value = SendFailed(req, account)
            }
        }
    }

    // A escolha lembrada vale só para este computador; a ligação conta × site (Account.sites) vale em qualquer um.
    private suspend fun remember(req: PendingRequest, account: Account) {
        val origin = req.msg.o
        try {
            if (repo.vault.value.siteChoices[DomainMatch.choiceKey(req.computer.channel, origin)] != account.id) {
                handler.rememberChoice(req.computer.channel, origin, account.id)
            }
            if (repo.vault.value.accounts.firstOrNull { it.id == account.id }?.sites?.contains(origin) == false) {
                repo.addSite(account.id, origin)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // O código já foi; só o "lembrar" falhou (disco): o próximo pedido deste site pergunta de novo.
        }
    }

    /**
     * Fechar a folha (Cancelar, "Ignorar pedido", Voltar, o véu). Fecha na hora; o computador recebe "nomatch" se o site
     * não tinha conta, "ignored" no resto. Depois de "Enviado" ou "Pedido expirou" não responde de novo.
     */
    fun dismiss() {
        val current = _ui.value ?: return
        val reason = when (current) {
            is Sent, is Expired, is Revoked -> null
            is NoMatch -> "nomatch"
            else -> "ignored"
        }
        job?.cancel()
        close()
        if (reason != null) scope.launch { rejectQuietly(current.req, reason) }
    }

    private fun close() {
        closeJob?.cancel()
        _ui.value = null
        onClose()
    }

    /** O app bloqueou: larga a folha sem responder (o pedido expira sozinho). */
    fun reset() {
        job?.cancel()
        closeJob?.cancel()
        _ui.value = null
    }

    // O `reject` lança se o repasse falhar; a tela já mostra o resultado, e o computador se vira com o prazo.
    private suspend fun rejectQuietly(req: PendingRequest, reason: String) {
        try {
            handler.reject(req, reason)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }
}
