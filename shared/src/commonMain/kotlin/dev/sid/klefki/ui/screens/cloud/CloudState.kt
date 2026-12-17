package dev.sid.klefki.ui.screens.cloud

import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.cloud.CloudCrypto
import dev.sid.klefki.cloud.CloudException
import dev.sid.klefki.cloud.CloudStatus
import dev.sid.klefki.cloud.CloudSync
import dev.sid.klefki.cloud.CloudSyncError
import dev.sid.klefki.cloud.DEFAULT_CLOUD_SERVER
import dev.sid.klefki.cloud.RecoveryCode
import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.ui.screens.settings.timeOfDay
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.io.IOException
import kotlin.io.encoding.Base64
import kotlin.random.Random

internal const val CODE_FILE = "klefki-codigo-de-recuperacao.txt"
internal const val CODE_MIME = "text/plain"
private const val ASKED = 3
private const val MINUTE = 60L
private const val HOUR = 3_600L
private const val DAY = 86_400L
private val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

/** A linha de status de Ajustes › Nuvem (frame 6.14): título, detalhe e o valor à direita ("ativa", em ok quando está salvo). */
internal data class StatusRow(val title: String, val supporting: String, val ok: Boolean)

/**
 * Textos e passos das telas da nuvem (frames 6.1 e 6.11 a 6.14). O motor ([CloudSync]) decide o que acontece; aqui só
 * se escolhe o que dizer. [clock] em segundos desde a época.
 */
class CloudState(
    private val repo: VaultRepository,
    private val cloud: CloudSync,
    private val platform: Platform,
    private val clock: () -> Long,
) {
    /** Recado passageiro para a tela Nuvem ("Nuvem ativa. Primeira cópia salva."); vive aqui porque a tela que o pede já saiu. */
    val notice = MutableStateFlow<String?>(null)

    val server: String get() = DEFAULT_CLOUD_SERVER.removePrefix("https://")

    /**
     * As 12 palavras antes do primeiro envio: guarda uma raiz nova, ainda desligada, se não houver uma (o mesmo estado
     * que uma tentativa de [CloudSync.activate] que falhou deixa). A nuvem só liga quando [CloudSync.activate] envia.
     */
    suspend fun prepare(): List<String> {
        if (repo.vault.value.cloud == null) {
            repo.setCloud { CloudConfig(b64u.encode(CloudCrypto.newRoot()), DEFAULT_CLOUD_SERVER, enabled = false) }
        }
        return cloud.recoveryWords()
    }

    /** As [ASKED] posições (1 a 12) que a confirmação pede, em ordem. */
    fun askedPositions(random: Random = Random): List<Int> = (1..RecoveryCode.WORDS).shuffled(random).take(ASKED).sorted()

    /** O texto do arquivo: só as palavras, numa linha, para colar direto em "Restaurar da nuvem". */
    fun fileText(words: List<String>): String = words.joinToString(" ") + "\n"

    /** O motivo, em português, de uma operação da nuvem ter falhado (frame 6.13). */
    fun reason(e: Exception): String = when {
        e is CloudException && e.status == 507 -> "O servidor está cheio."
        e is CloudException && e.status == 429 -> "Muitas nuvens criadas desta rede hoje. Tente amanhã."
        e is CloudException -> "A nuvem respondeu com erro (HTTP ${e.status})."
        e is CloudSyncError -> e.message.orEmpty()
        e is IOException -> "Sem conexão com o servidor."
        else -> "Erro inesperado."
    }

    /** O texto da linha "Nuvem" de Ajustes (frame 6.17: os 7 status do motor). */
    fun settingsLine(c: CloudConfig?, status: CloudStatus): String {
        if (c?.enabled != true) return "Desligada"
        return when (status) {
            CloudStatus.Off -> "Desligada"
            CloudStatus.Sending -> "Enviando…"
            is CloudStatus.Saved -> "Salvo ${ago(status.at)}"
            is CloudStatus.Offline -> "Sem conexão desde ${shortDate(status.since)} · tenta de novo sozinho"
            CloudStatus.Full -> "Espaço da nuvem cheio · mudanças ficam só aqui"
            is CloudStatus.Failed -> status.message
        }
    }

    /** A linha "status" da tela Nuvem ligada. Com um cofre antigo a apagar a falha é do apagamento, e o envio segue salvo. */
    internal fun statusRow(c: CloudConfig, status: CloudStatus): StatusRow {
        val saved = "Envia sozinho depois de cada mudança"
        return when {
            status is CloudStatus.Failed && c.pendingDeletes.isNotEmpty() && c.lastOkAt != null ->
                StatusRow("Salvo ${ago(c.lastOkAt)}", "Cofre novo · envia sozinho depois de cada mudança", ok = true)
            status is CloudStatus.Saved -> StatusRow("Salvo ${ago(status.at)}", saved, ok = true)
            status is CloudStatus.Sending -> StatusRow("Enviando…", "Cópia cifrada a caminho do servidor", ok = false)
            status is CloudStatus.Offline ->
                StatusRow("Sem conexão desde ${shortDate(status.since)}", "Tenta de novo sozinho e ao abrir o app", ok = false)
            status is CloudStatus.Full -> StatusRow("Espaço da nuvem cheio", "Mudanças ficam só neste celular", ok = false)
            status is CloudStatus.Failed -> StatusRow("Falha ao enviar", status.message, ok = false)
            else -> StatusRow("Nuvem ligada", saved, ok = false)
        }
    }

    /** "Hoje às 13:52 · restaurar não apaga nada" (frame 6.14): a data da versão anterior no fuso do aparelho. */
    fun previousText(createdAt: Long): String {
        val offset = platform.clockSettings.utcOffsetSeconds(createdAt)
        val now = clock()
        val today = (now + platform.clockSettings.utcOffsetSeconds(now)).floorDiv(DAY)
        val day = (createdAt + offset).floorDiv(DAY)
        val whenText = when (day) {
            today -> "Hoje"
            today - 1 -> "Ontem"
            else -> BackupFile.civilDate(day).take(5)
        }
        return "$whenText às ${timeOfDay(createdAt, offset).take(5)} · restaurar não apaga nada"
    }

    /** "agora" ou "há 2 min": o tempo desde [at]. */
    private fun ago(at: Long): String {
        val seconds = (clock() - at).coerceAtLeast(0)
        return when {
            seconds < MINUTE -> "agora"
            seconds < HOUR -> "há ${seconds / MINUTE} min"
            seconds < DAY -> "há ${seconds / HOUR} h"
            seconds < 2 * DAY -> "há 1 dia"
            else -> "há ${seconds / DAY} dias"
        }
    }

    // "14/12", no fuso do aparelho. civilDate devolve dd/mm/aaaa.
    private fun shortDate(epochSeconds: Long): String {
        val local = epochSeconds + platform.clockSettings.utcOffsetSeconds(epochSeconds)
        return BackupFile.civilDate(local.floorDiv(DAY)).take(5)
    }
}
