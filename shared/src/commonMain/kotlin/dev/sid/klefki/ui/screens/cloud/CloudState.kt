package dev.sid.klefki.ui.screens.cloud

import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.cloud.CloudException
import dev.sid.klefki.cloud.CloudStatus
import dev.sid.klefki.cloud.CloudSyncError
import dev.sid.klefki.cloud.DELETE_FAILED
import dev.sid.klefki.cloud.DEFAULT_CLOUD_SERVER
import dev.sid.klefki.cloud.NO_VAULT_MESSAGE
import dev.sid.klefki.cloud.RecoveryCode
import dev.sid.klefki.cloud.RecoveryCodeError
import dev.sid.klefki.cloud.VAULT_GONE_MESSAGE
import dev.sid.klefki.cloud.switchesTo
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.ui.screens.settings.timeOfDay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.io.IOException
import kotlin.random.Random

internal const val CODE_FILE = "klefki-codigo-de-recuperacao.txt"
internal const val CODE_MIME = "text/plain"
private const val ASKED = 3
private const val MINUTE = 60L
private const val HOUR = 3_600L
private const val DAY = 86_400L
private val MONTHS = listOf("jan.", "fev.", "mar.", "abr.", "mai.", "jun.", "jul.", "ago.", "set.", "out.", "nov.", "dez.")
private const val NO_CLOUD = "Nenhuma nuvem com este código. Confira as palavras; se gerou um código novo depois, use o novo."
private const val NOT_MATCHING = "As palavras não conferem. Confira a ordem e se falta ou sobra alguma."

/** O que a tela de restaurar mostra sob o campo: quantas palavras há e, com as 12, o erro que o celular já acha sozinho. */
internal data class WordsCheck(val count: Int, val error: String?) {
    val ready: Boolean get() = count == RecoveryCode.WORDS && error == null
}

/** Por que restaurar falhou: sem rede (aviso neutro, as palavras ficam) ou um motivo (aviso de erro). */
internal sealed interface RestoreFailure {
    data object Offline : RestoreFailure
    data class Reason(val text: String) : RestoreFailure
}

/** A linha de status de Ajustes › Nuvem (frame 6.14): título, detalhe e o valor à direita ("ativa", em ok quando está salvo). */
internal data class StatusRow(val title: String, val supporting: String, val ok: Boolean)

/**
 * Textos e passos das telas da nuvem (frames 6.1 e 6.11 a 6.14). O motor (CloudSync) decide o que acontece; aqui só
 * se escolhe o que dizer. [clock] em segundos desde a época.
 */
class CloudState(
    private val platform: Platform,
    private val clock: () -> Long,
) {
    /** Recado passageiro para a tela Nuvem ("Nuvem ativa. Primeira cópia salva."); vive aqui porque a tela que o pede já saiu. */
    val notice = MutableStateFlow<String?>(null)

    /** Quantas contas o arquivo restaurado trouxe, enquanto a pergunta "Guardar na nuvem também?" espera a lista (frame 6.5); null = sem pergunta. */
    val askAfterRestore = MutableStateFlow<Int?>(null)

    val server: String get() = DEFAULT_CLOUD_SERVER.removePrefix("https://")

    /** As [ASKED] posições (1 a 12) que a confirmação pede, em ordem. */
    fun askedPositions(random: Random = Random): List<Int> = (1..RecoveryCode.WORDS).shuffled(random).take(ASKED).sorted()

    /** O texto do arquivo: só as palavras, numa linha, para colar direto em "Restaurar da nuvem". */
    fun fileText(words: List<String>): String = words.joinToString(" ") + "\n"

    /** O motivo, em português, de uma operação da nuvem ter falhado (frame 6.13). */
    fun reason(e: Exception): String = when {
        e is CloudException && e.status == 507 -> "O servidor está cheio."
        e is CloudException && e.status == 404 -> VAULT_GONE_MESSAGE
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

    /** O servidor não tem mais o cofre deste código (404): a tela oferece criá-lo de novo, nunca o app sozinho. */
    internal fun isVaultGone(status: CloudStatus): Boolean = status is CloudStatus.Failed && status.message == VAULT_GONE_MESSAGE

    /** A linha "status" da tela Nuvem ligada. Com um cofre antigo a apagar a falha é do apagamento, e o envio segue salvo. */
    internal fun statusRow(c: CloudConfig, status: CloudStatus): StatusRow {
        val saved = "Envia sozinho depois de cada mudança"
        return when {
            status is CloudStatus.Failed && c.lastError == DELETE_FAILED && c.pendingDeletes.isNotEmpty() && c.lastOkAt != null ->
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
    fun previousText(createdAt: Long): String = "${dayAt(createdAt)} às ${clockAt(createdAt)} · restaurar não apaga nada"

    /** "Salva hoje às 13:52, antes do último envio. …" (frame 6.15). */
    fun previousIntro(createdAt: Long): String {
        val day = dayAt(createdAt).let { if (it.first().isDigit()) "em $it" else it.lowercase() }
        return "Salva $day às ${clockAt(createdAt)}, antes do último envio. Restaurar traz de volta as contas dela que foram apagadas ou mudadas depois. Contas criadas depois continuam."
    }

    /** "Mudanças não salvas na nuvem desde 13 dez." (frame 1.1): a primeira mudança sem envio, no fuso do aparelho. */
    fun unsavedText(since: Long): String {
        val local = since + platform.clockSettings.utcOffsetSeconds(since)
        val (day, month) = BackupFile.civilDate(local.floorDiv(DAY)).take(5).split("/")
        return "Mudanças não salvas na nuvem desde ${day.toInt()} ${MONTHS[month.toInt() - 1]}"
    }

    /** Confere as palavras no celular, antes de qualquer pedido (frame 6.16). */
    internal fun checkWords(text: String): WordsCheck {
        val words = RecoveryCode.parse(text)
        if (words.size < RecoveryCode.WORDS) return WordsCheck(words.size, null)
        val error = try {
            RecoveryCode.decode(words)
            null
        } catch (e: RecoveryCodeError.UnknownWord) {
            "A palavra ${e.index} (“${e.word}”) não está na lista. Confira a grafia."
        } catch (e: RecoveryCodeError) {
            NOT_MATCHING
        }
        return WordsCheck(words.size, error)
    }

    /** Restaurar [text] troca a nuvem em que este celular salva? A regra é a do motor ([switchesTo]); vale antes de baixar. */
    internal fun switchesCloud(current: CloudConfig?, text: String): Boolean =
        current.switchesTo(RecoveryCode.decode(RecoveryCode.parse(text)))

    internal fun restoreFailure(e: Exception): RestoreFailure = when {
        e is IOException -> RestoreFailure.Offline
        e is CloudSyncError && e.message == NO_VAULT_MESSAGE -> RestoreFailure.Reason(NO_CLOUD)
        else -> RestoreFailure.Reason("Não foi possível restaurar. ${reason(e)}")
    }

    /** O recado ao voltar à lista (frame 6.18): "Nuvem restaurada · 14 contas, 3 novas neste celular." */
    fun restoredText(total: Int, added: Int): String {
        val news = when (added) {
            0 -> "nenhuma nova"
            1 -> "1 nova"
            else -> "$added novas"
        }
        return "Nuvem restaurada · ${if (total == 1) "1 conta" else "$total contas"}, $news neste celular."
    }

    /** Quantas contas a restauração da versão trouxe de volta: as que não estavam e as que voltaram a ser como eram (o carimbo de hora não conta). */
    fun returnedCount(before: List<Account>, after: List<Account>): Int {
        val old = before.associateBy { it.id }
        return after.count { a -> old[a.id]?.let { it.copy(updatedAt = 0) != a.copy(updatedAt = 0) } ?: true }
    }

    /** O recado de Ajustes › Nuvem (frame 6.18): "Versão anterior restaurada. 2 contas voltaram; nada foi apagado." */
    fun previousRestoredText(returned: Int): String = when (returned) {
        0 -> "Versão anterior restaurada. Nenhuma conta voltou; nada foi apagado."
        1 -> "Versão anterior restaurada. 1 conta voltou; nada foi apagado."
        else -> "Versão anterior restaurada. $returned contas voltaram; nada foi apagado."
    }

    // "Hoje", "Ontem" ou "13/12", no fuso do aparelho.
    private fun dayAt(epochSeconds: Long): String {
        val offset = platform.clockSettings.utcOffsetSeconds(epochSeconds)
        val now = clock()
        val today = (now + platform.clockSettings.utcOffsetSeconds(now)).floorDiv(DAY)
        val day = (epochSeconds + offset).floorDiv(DAY)
        return when (day) {
            today -> "Hoje"
            today - 1 -> "Ontem"
            else -> BackupFile.civilDate(day).take(5)
        }
    }

    private fun clockAt(epochSeconds: Long): String = timeOfDay(epochSeconds, platform.clockSettings.utcOffsetSeconds(epochSeconds)).take(5)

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
