package dev.sid.klefki.pairing

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.params
import dev.sid.klefki.totp.Totp
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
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
    /** Canal do repasse onde o pedido chegou: o do pareamento (v1) ou o derivado do número do pedido (v2). */
    val channel: String = computer.channel,
    /** v2: o número do pedido; -1 no v1. */
    val index: Long = -1,
    /** O computador desfez o pareamento (v2): ele já saiu do cofre e [msg] não é pedido ([RequestMsg.t] = "revoked"). */
    val revoked: Boolean = false,
)

sealed interface SendResult {
    data object Sent : SendResult

    data class Failed(val reason: String) : SendResult
}

sealed interface PairResult {
    data class Paired(val computer: Computer) : PairResult

    data object Expired : PairResult

    /** v2: o usuário disse que os códigos não batem (ou desistiu); nada foi gravado. */
    data object Cancelled : PairResult
}

/**
 * Lado do app dos protocolos v1 e v2 (protocol/README.md). [nowMillis] é em milissegundos desde a época: o `ts` do protocolo
 * (o relógio do [VaultRepository] é em segundos). Falhas de rede ou do repasse saem como exceção, salvo onde dito.
 */
class RequestHandler(
    private val repo: VaultRepository,
    private val relay: RelayClient,
    private val nowMillis: () -> Long,
    private val pairWindow: Duration = 10.seconds,
    private val pairPoll: Duration = 1.seconds,
    private val ackWindow: Duration = 60.seconds,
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
                    launch { fetch(computer).forEach { found.trySend(it) } }
                }
            }
        }
        return buildList { while (true) add(found.tryReceive().getOrNull() ?: break) }
    }

    // v1: o slot req do canal do pareamento. v2: os canais dos pedidos next - 1 .. next + 1 (a extensão nunca passa de
    // dois pedidos sem resposta; o anterior cobre a resposta que ela não viu).
    private suspend fun fetch(c: Computer): List<PendingRequest> {
        val route = c.routeKeyB64 ?: return listOfNotNull(fetchAt(c, c.channel, -1))
        val revokedAt = c.revokedAt
        if (revokedAt != null && nowMillis() - revokedAt > TOMBSTONE_MILLIS) {
            repo.removeComputer(c.channel)
            return emptyList()
        }
        val secret = b64u.decode(route)
        return (maxOf(0L, c.next - 1)..c.next + 1).mapNotNull { fetchAt(c, PairingCrypto.requestChannel(secret, it), it) }
    }

    private suspend fun fetchAt(c: Computer, channel: String, index: Long): PendingRequest? {
        try {
            val blob = relay.get(c.relay, channel, Slot.REQ, 0) ?: return null
            val key = b64u.decode(c.sessionKeyB64)
            val v = if (index < 0) 1 else 2
            val text = try {
                PairingCrypto.open(key, channel, Slot.REQ, blob, v = v)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                relay.delete(c.relay, channel, Slot.REQ)
                return null
            }
            val obj = runCatching { Messages.json.parseToJsonElement(text).jsonObject }.getOrNull()
            if (v == 2 && obj?.get("t")?.jsonPrimitive?.content == "revoked") {
                repo.removeComputer(c.channel)
                quietly { relay.delete(c.relay, channel, Slot.REQ) }
                if (c.revokedAt != null) return null
                val ts = obj["ts"]?.jsonPrimitive?.longOrNull ?: nowMillis()
                return PendingRequest(c, RequestMsg("revoked", "", "", ts), "", false, emptyList(), channel, index, revoked = true)
            }
            val msg = try {
                Messages.json.decodeFromString(RequestMsg.serializer(), text).also { require(it.t == "req") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                relay.delete(c.relay, channel, Slot.REQ)
                return null
            }
            if (c.revokedAt != null) {
                // Removido neste celular: a extensão fica sabendo agora, no pedido seguinte, e o computador some de vez.
                respond(PendingRequest(c, msg, "", false, emptyList(), channel, index), ResponseMsg("revoked", msg.id, ts = nowMillis()))
                repo.removeComputer(c.channel)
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
                channel = channel,
                index = index,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
    }

    /**
     * Responde com o código de [snapshot], lido de novo no cofre. Faltando até 3 s para ele expirar, espera o próximo período e envia o novo.
     * Não confere a validade do pedido (isso é da tela) nem lembra a escolha ([rememberChoice]).
     */
    suspend fun send(req: PendingRequest, snapshot: Account): SendResult {
        // A conta da tela é uma foto de quando o pedido chegou: lixeira, exclusão ou novo segredo valem desde já.
        val account = repo.vault.value.accounts.firstOrNull { it.id == snapshot.id } ?: return SendResult.Failed("gone")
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
        val v = if (req.index < 0) 1 else 2
        relay.put(c.relay, req.channel, Slot.RES, PairingCrypto.seal(b64u.decode(c.sessionKeyB64), req.channel, Slot.RES, json, v = v))
        if (v == 2) {
            repo.applyMerged { vault ->
                vault.copy(computers = vault.computers.map { if (it.channel == c.channel) it.copy(next = maxOf(it.next, req.index + 1)) else it })
            }
        }
        // O código já chegou à extensão: se o DELETE falhar, o TTL do repasse limpa o slot.
        quietly { relay.delete(c.relay, req.channel, Slot.REQ) }
    }

    /**
     * "Remover" na lista. Um computador v1 sai na hora. Um v2 fica escondido até o próximo pedido dele, que recebe
     * "revoked" (a extensão mostra "O pareamento foi removido no celular"), ou até 30 dias sem pedido.
     */
    suspend fun revoke(channel: String) {
        val c = repo.vault.value.computers.firstOrNull { it.channel == channel } ?: return
        repo.removeComputer(channel)
        if (c.routeKeyB64 != null && c.revokedAt == null) repo.addComputer(c.copy(revokedAt = nowMillis()))
    }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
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
     * Pareia com a extensão do QR. A chave privada do app não sai daqui.
     *
     * v1 (QR sem `p=2`): grava o slot `pair` e espera a extensão consumi-lo (o slot some). Passada a janela ([pairWindow])
     * o slot é apagado e o resultado é [PairResult.Expired]. [confirm] não é chamado.
     *
     * v2: grava o slot `pair` e chama [confirm] com o código de 6 dígitos, que a extensão mostra também; false (ou um
     * "cancel" da extensão no slot `req`) = [PairResult.Cancelled], e um "cancel" selado vai para a extensão no `res`.
     * Confirmado, manda o ack selado no slot `res` e só grava o computador quando o ack da extensão (depois do clique
     * "Os códigos são iguais" no popup) chega no slot `req` e é apagado de lá (até [ackWindow]; senão [PairResult.Expired]).
     * Uma falha de rede sai como exceção; repetir com o mesmo QR mostra o mesmo código.
     */
    suspend fun pair(info: PairInfo, deviceName: String, confirm: suspend (sas: String) -> Boolean = { true }): PairResult {
        if (info.max >= 2) return pairV2(info, deviceName, confirm)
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

    // v2: a chave do último QR. "Tentar de novo" com o mesmo QR reusa a chave, e com ela o código que a extensão já mostra.
    private var lastV2: Pair<String, EcKeyPair>? = null

    private suspend fun pairV2(info: PairInfo, deviceName: String, confirm: suspend (sas: String) -> Boolean): PairResult {
        val qr = info.channel + info.extensionPub
        val mine = lastV2?.takeIf { it.first == qr }?.second ?: PairingCrypto.generateKeyPair().also { lastV2 = qr to it }
        val s = PairingCrypto.v2Secrets(mine, info.extensionPub, info.channel, info.extensionPub, mine.publicB64)
        val plain = Messages.json.encodeToString(PairPlain.serializer(), PairPlain("pair", deviceName))
        val sealed = PairingCrypto.seal(s.key, info.channel, Slot.PAIR, plain, v = 2)
        val body = Messages.json.encodeToString(PairMsg.serializer(), PairMsg(2, mine.publicB64, sealed))
        relay.put(info.relay, info.channel, Slot.PAIR, b64u.encode(body.encodeToByteArray()))
        val tell = suspend { t: String -> quietly { relay.put(info.relay, info.channel, Slot.RES, PairingCrypto.seal(s.key, info.channel, Slot.RES, t, v = 2)) } }
        val fromExtension = suspend {
            relay.get(info.relay, info.channel, Slot.REQ, 0)?.let { runCatching { PairingCrypto.open(s.key, info.channel, Slot.REQ, it, v = 2) }.getOrNull() }
        }
        // O código fica na tela até a resposta aqui ou um "cancel" da extensão (Cancelar ou fim do tempo lá).
        val same = coroutineScope {
            val answer = async { confirm(s.sas) }
            val watch = async {
                while (runCatching { fromExtension() }.getOrNull() != CANCEL) delay(pairPoll)
                null
            }
            select<Boolean?> {
                answer.onAwait { it }
                watch.onAwait { it }
            }.also { answer.cancel(); watch.cancel() }
        }
        if (same != true) {
            quietly { relay.delete(info.relay, info.channel, Slot.PAIR) }
            if (same == null) quietly { relay.delete(info.relay, info.channel, Slot.REQ) } else tell(CANCEL)
            lastV2 = null
            return PairResult.Cancelled
        }
        relay.put(info.relay, info.channel, Slot.RES, PairingCrypto.seal(s.key, info.channel, Slot.RES, ACK, v = 2))
        // A extensão grava só quando o ack dela some do slot req: este lado grava só depois de apagá-lo de fato.
        // A janela conta pelo relógio e pelas pausas, o que acabar primeiro (um repasse lento não a estica).
        val start = nowMillis()
        var waited = Duration.ZERO
        var acked = false
        while (true) {
            try {
                when (if (acked) ACK else fromExtension()) {
                    ACK -> {
                        acked = true
                        relay.delete(info.relay, info.channel, Slot.REQ)
                        lastV2 = null
                        val computer = Computer(info.channel, info.name, info.relay, b64u.encode(s.key), nowMillis(), routeKeyB64 = b64u.encode(s.route))
                        repo.addComputer(computer)
                        return PairResult.Paired(computer)
                    }
                    CANCEL -> {
                        quietly { relay.delete(info.relay, info.channel, Slot.REQ) }
                        quietly { relay.delete(info.relay, info.channel, Slot.RES) }
                        lastV2 = null
                        return PairResult.Cancelled
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Repasse fora do ar por um instante: tenta de novo dentro da janela.
            }
            if (waited >= ackWindow || nowMillis() - start >= ackWindow.inWholeMilliseconds) break
            delay(pairPoll)
            waited += pairPoll
        }
        tell(CANCEL) // no lugar do ack: a extensão para de esperar
        lastV2 = null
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
        const val TOMBSTONE_MILLIS = 30L * 24 * 60 * 60 * 1_000
        const val ACK = """{"t":"ack"}"""
        const val CANCEL = """{"t":"cancel"}"""
    }
}
