package dev.sid.klefki.pairing

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.params
import dev.sid.klefki.totp.Totp
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Um pedido de código lido do repasse. [expired] pedidos continuam na lista: a tela mostra "Pedido expirou" e rejeita. */
data class PendingRequest(
    val computer: Computer,
    val msg: RequestMsg,
    /** Domínio registrável de [RequestMsg.o] (ou o próprio host, se não houver). */
    val site: String,
    val expired: Boolean,
    val candidates: List<Account>,
)

sealed interface SendResult {
    data object Sent : SendResult

    data class Failed(val reason: String) : SendResult
}

sealed interface PairResult {
    data class Paired(val computer: Computer) : PairResult

    data object Expired : PairResult
}

/**
 * Lado do app do protocolo v1 (protocol/README.md). [nowMillis] é em milissegundos desde a época: o `ts` do protocolo
 * (o relógio do [VaultRepository] é em segundos). Falhas de rede ou do repasse saem como exceção, salvo onde dito.
 */
class RequestHandler(
    private val repo: VaultRepository,
    private val relay: RelayClient,
    private val nowMillis: () -> Long,
    private val pairWindow: Duration = 10.seconds,
    private val pairPoll: Duration = 1.seconds,
) {
    private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    /**
     * O pedido de cada computador pareado, lido com `wait = 0`. Em 5 s devolve o que já chegou; um repasse com
     * falha ou um blob que não abre só tira aquele computador (o blob inválido é apagado).
     */
    suspend fun pending(): List<PendingRequest> {
        val found = Channel<PendingRequest>(Channel.UNLIMITED)
        withTimeoutOrNull(PENDING_BUDGET) {
            coroutineScope {
                for (computer in repo.vault.value.computers) {
                    launch { fetch(computer)?.let { found.trySend(it) } }
                }
            }
        }
        return buildList { while (true) add(found.tryReceive().getOrNull() ?: break) }
    }

    private suspend fun fetch(c: Computer): PendingRequest? {
        try {
            val blob = relay.get(c.relay, c.channel, Slot.REQ, 0) ?: return null
            val key = b64u.decode(c.sessionKeyB64)
            val msg = try {
                Messages.json.decodeFromString(RequestMsg.serializer(), PairingCrypto.open(key, c.channel, Slot.REQ, blob))
                    .also { require(it.t == "req") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                relay.delete(c.relay, c.channel, Slot.REQ)
                return null
            }
            val now = nowMillis()
            val expired = !isValid(msg.ts, now)
            if (!expired) repo.touchComputer(c.channel, now)
            val vault = repo.vault.value
            return PendingRequest(
                computer = c,
                msg = msg,
                site = DomainMatch.registrableDomain(msg.o) ?: DomainMatch.host(msg.o) ?: msg.o,
                expired = expired,
                candidates = DomainMatch.candidates(c.channel, msg.o, vault.accounts, vault.siteChoices),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
    }

    /**
     * Responde com o código de [account]. Faltando até 3 s para ele expirar, espera o próximo período e envia o novo.
     * Não confere a validade do pedido (isso é da tela) nem lembra a escolha ([rememberChoice]).
     */
    suspend fun send(req: PendingRequest, account: Account): SendResult {
        val params = runCatching { account.params() }.getOrNull() ?: return SendResult.Failed("secret")
        val periodMillis = params.periodSeconds * 1_000L
        val untilNext = periodMillis - nowMillis() % periodMillis
        if (untilNext <= EXPIRY_GUARD_MILLIS) delay(untilNext + CLOCK_MARGIN_MILLIS)
        val code = Totp.code(params, nowMillis() / 1_000)
        return try {
            respond(req, ResponseMsg("code", req.msg.id, c = code, ts = nowMillis()))
            SendResult.Sent
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SendResult.Failed("relay")
        }
    }

    /** [reason]: "nomatch", "expired" ou "ignored". */
    suspend fun reject(req: PendingRequest, reason: String) =
        respond(req, ResponseMsg("reject", req.msg.id, r = reason, ts = nowMillis()))

    private suspend fun respond(req: PendingRequest, res: ResponseMsg) {
        val c = req.computer
        val json = Messages.json.encodeToString(ResponseMsg.serializer(), res)
        relay.put(c.relay, c.channel, Slot.RES, PairingCrypto.seal(b64u.decode(c.sessionKeyB64), c.channel, Slot.RES, json))
        // O código já chegou à extensão: se o DELETE falhar, o TTL do repasse limpa o slot.
        try {
            relay.delete(c.relay, c.channel, Slot.REQ)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }

    /** Grava a conta escolhida para a origem exata do pedido ([RequestMsg.o]) vinda do computador [channel]; só o par é chave de `siteChoices`. */
    suspend fun rememberChoice(channel: String, origin: String, accountId: String) =
        repo.setSiteChoice(DomainMatch.choiceKey(channel, origin), accountId)

    /** A regra única de validade: o pedido vale 60 s a partir de [ts] e aceita até 30 s de `ts` no futuro (relógios diferentes). */
    internal fun isValid(ts: Long, now: Long): Boolean = now - ts <= VALID_MILLIS && ts - now <= FUTURE_MILLIS

    /**
     * Pareia com a extensão do QR: grava o slot `pair` e espera a extensão consumi-lo (o slot some). Passada a janela
     * ([pairWindow]) o slot é apagado e o resultado é [PairResult.Expired]. A chave privada do app não sai daqui.
     */
    suspend fun pair(info: PairInfo, deviceName: String): PairResult {
        val mine = PairingCrypto.generateKeyPair()
        val key = PairingCrypto.deriveSessionKey(mine, info.extensionPub, info.channel)
        val plain = Messages.json.encodeToString(PairPlain.serializer(), PairPlain("pair", deviceName))
        val sealed = PairingCrypto.seal(key, info.channel, Slot.PAIR, plain)
        val body = Messages.json.encodeToString(PairMsg.serializer(), PairMsg(1, mine.publicB64, sealed))
        relay.put(info.relay, info.channel, Slot.PAIR, b64u.encode(body.encodeToByteArray()))
        var waited = Duration.ZERO
        while (waited < pairWindow) {
            delay(pairPoll)
            waited += pairPoll
            if (relay.get(info.relay, info.channel, Slot.PAIR, 0) == null) return paired(info, key)
        }
        // Uma última olhada: a extensão pode ter consumido o slot no intervalo final.
        if (relay.get(info.relay, info.channel, Slot.PAIR, 0) == null) return paired(info, key)
        relay.delete(info.relay, info.channel, Slot.PAIR)
        return PairResult.Expired
    }

    private suspend fun paired(info: PairInfo, key: ByteArray): PairResult {
        val computer = Computer(info.channel, info.name, info.relay, b64u.encode(key), nowMillis())
        repo.addComputer(computer)
        return PairResult.Paired(computer)
    }

    private companion object {
        val PENDING_BUDGET = 5.seconds
        const val VALID_MILLIS = 60_000L
        const val FUTURE_MILLIS = 30_000L
        const val EXPIRY_GUARD_MILLIS = 3_000L
        const val CLOCK_MARGIN_MILLIS = 50L
    }
}
