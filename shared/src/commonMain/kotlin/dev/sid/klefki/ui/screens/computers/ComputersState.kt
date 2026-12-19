package dev.sid.klefki.ui.screens.computers

import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.model.Computer
import dev.sid.klefki.pairing.PairResult
import dev.sid.klefki.pairing.PairUri
import dev.sid.klefki.pairing.RequestHandler
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val NOT_KLEFKI = "Este QR não é de uma extensão Klefki"
private const val EXPIRED = "QR expirado. Abra o popup da extensão de novo."
private const val NO_RELAY = "Sem conexão com o repasse."
private const val CANCELLED = "Pareamento cancelado."
private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR
private val MONTHS = listOf("jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez")

/** O que o leitor de QR de "Parear computador" mostra (frames 6.8 e 6.10). */
sealed interface PairStatus {
    data object Scanning : PairStatus

    data object Pairing : PairStatus

    /** v2: o código de 6 dígitos ("123 456") que a extensão também mostra; espera [ComputersState.confirmCode]. */
    data class Confirm(val code: String) : PairStatus

    /** [retry]: a falha é de rede e o mesmo QR ainda serve ("Tentar de novo"). */
    data class Failed(val message: String, val retry: Boolean = false) : PairStatus

    data object Paired : PairStatus
}

/**
 * Computadores pareados (frame 6.7) e o fluxo de parear por QR (6.8, 6.10). [now] é em milissegundos, como os
 * carimbos de [Computer]. [onPaired] é chamado quando o pareamento conclui (a tela volta à lista).
 */
class ComputersState(
    private val repo: VaultRepository,
    private val platform: Platform,
    private val handler: RequestHandler,
    private val now: () -> Long,
    private val onPaired: () -> Unit = {},
) {
    private val _status = MutableStateFlow<PairStatus>(PairStatus.Scanning)
    val status: StateFlow<PairStatus> = _status.asStateFlow()

    /** Recado da lista ("Notebook · Chrome pareado"); quem o mostra o zera. */
    val notice = MutableStateFlow<String?>(null)

    private var lastQr: String? = null
    private var answer: CompletableDeferred<Boolean>? = null

    /** Volta o leitor ao início, ao abrir a tela. */
    fun reset() {
        _status.value = PairStatus.Scanning
        lastQr = null
    }

    /**
     * Um QR lido pela câmera, que o devolve várias vezes por segundo: com um pareamento em curso, ou o mesmo QR que
     * já falhou, não faz nada (o erro fica na tela até [retry] ou até outro QR aparecer).
     */
    suspend fun onScan(text: String) {
        val qr = text.trim()
        if (_status.value is PairStatus.Pairing || _status.value is PairStatus.Confirm || _status.value == PairStatus.Paired) return
        if (_status.value is PairStatus.Failed && qr == lastQr) return
        pair(qr)
    }

    /** "Tentar de novo" depois de um erro de conexão: o mesmo QR. */
    suspend fun retry() {
        val qr = lastQr ?: return
        if (_status.value is PairStatus.Failed) pair(qr)
    }

    private suspend fun pair(qr: String) {
        lastQr = qr
        val info = PairUri.parse(qr).getOrNull()
        if (info == null) {
            _status.value = PairStatus.Failed(NOT_KLEFKI)
            return
        }
        _status.value = PairStatus.Pairing
        try {
            val r = handler.pair(info, platform.deviceName) { sas ->
                val decision = CompletableDeferred<Boolean>().also { answer = it }
                _status.value = PairStatus.Confirm("${sas.take(3)} ${sas.drop(3)}")
                decision.await().also { _status.value = PairStatus.Pairing }
            }
            when (r) {
                is PairResult.Paired -> {
                    notice.value = "${r.computer.name} pareado"
                    _status.value = PairStatus.Paired
                    onPaired()
                }
                PairResult.Expired -> _status.value = PairStatus.Failed(EXPIRED)
                PairResult.Cancelled -> _status.value = PairStatus.Failed(CANCELLED)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // ponytail: toda falha de pair() (repasse, rede, gravação) vira "sem conexão"; separar se a mensagem enganar.
            _status.value = PairStatus.Failed(NO_RELAY, retry = true)
        }
    }

    /** "Confirmar" (true) ou "Cancelar" (false) com o código na tela. */
    fun confirmCode(same: Boolean) {
        answer?.complete(same)
        answer = null
    }

    /** Remover da lista; um computador v2 ainda fica sabendo no próximo pedido dele ([RequestHandler.revoke]). */
    suspend fun remove(channel: String) = handler.revoke(channel)

    /** Os computadores que a lista mostra: sem os removidos que ainda esperam para avisar a extensão. */
    fun listed(computers: List<Computer>): List<Computer> = computers.filter { it.revokedAt == null }

    /** A linha da seção na tela de Ajustes (frame 6.1): "1 computador · Notebook · Chrome". */
    fun summary(all: List<Computer>): String {
        val computers = listed(all)
        return when (computers.size) {
            0 -> "Nenhum pareado"
            1 -> "1 computador · ${computers.single().name}"
            else -> "${computers.size} computadores"
        }
    }

    /** "Pareado em 14 dez · último pedido há 2 min" (frame 6.10). */
    fun details(c: Computer): String {
        val last = c.lastRequestAt?.let { "último pedido ${ago(now() - it)}" } ?: "nenhum pedido ainda"
        return "Pareado em ${shortDate(c.pairedAt)} · $last"
    }

    private fun ago(millis: Long) = when {
        millis < MINUTE -> "agora há pouco"
        millis < HOUR -> "há ${millis / MINUTE} min"
        millis < DAY -> "há ${millis / HOUR} h"
        millis < 2 * DAY -> "há 1 dia"
        else -> "há ${millis / DAY} dias"
    }

    // "14 dez", no fuso do aparelho. civilDate devolve dd/mm/aaaa.
    private fun shortDate(epochMillis: Long): String {
        val seconds = epochMillis.floorDiv(1_000L)
        val local = seconds + platform.clockSettings.utcOffsetSeconds(seconds)
        val (day, month) = BackupFile.civilDate(local.floorDiv(86_400L)).split('/')
        return "${day.toInt()} ${MONTHS[month.toInt() - 1]}"
    }
}
