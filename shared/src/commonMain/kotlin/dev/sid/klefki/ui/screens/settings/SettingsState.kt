package dev.sid.klefki.ui.screens.settings

import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Opções de "Bloquear após" (frame 6.6) e de "Limpar área de transferência", em segundos. */
internal val LOCK_AFTER_OPTIONS = listOf(0, 30, 60, 300)
internal val CLIPBOARD_CLEAR_OPTIONS = listOf(15, 30, 60)

/** "Imediatamente", "30 s", "1 min", "5 min". */
internal fun durationLabel(seconds: Int): String = when {
    seconds == 0 -> "Imediatamente"
    seconds >= 60 && seconds % 60 == 0 -> "${seconds / 60} min"
    else -> "$seconds s"
}

/**
 * A linha "Sincronia do relógio" e o resumo da tela de detalhe: [value] vai à direita (e é o número grande do detalhe),
 * [warn] o pinta de aviso e abre o detalhe, [caption] diz quem está errado.
 */
internal data class ClockRow(val value: String, val supporting: String, val caption: String, val warn: Boolean)

private const val CLOCK_WARN_SECONDS = 15
private const val DAY_SECONDS = 86_400L

/** [offset] é a hora de rede menos a do aparelho: positivo = o aparelho está atrasado. */
internal fun clockRow(offset: Long): ClockRow {
    val size = abs(offset)
    val supporting = "Comparado à hora de rede"
    if (size < CLOCK_WARN_SECONDS) return ClockRow("ok · ±$size s", supporting, supporting, warn = false)
    val behind = offset > 0
    return ClockRow(
        value = "${if (behind) "-" else "+"}$size s",
        supporting = supporting,
        caption = if (behind) "relógio do aparelho atrasado" else "relógio do aparelho adiantado",
        warn = true,
    )
}

/** "14:32:47": a hora do dia de [epochSeconds] no fuso que está [utcOffsetSeconds] de UTC. */
internal fun timeOfDay(epochSeconds: Long, utcOffsetSeconds: Int): String {
    val day = (epochSeconds + utcOffsetSeconds).mod(DAY_SECONDS)
    return "${(day / 3_600).pad()}:${(day % 3_600 / 60).pad()}:${(day % 60).pad()}"
}

/** "1 conta", "12 contas". */
internal fun accountsLabel(count: Int) = if (count == 1) "1 conta" else "$count contas"

private fun Long.pad() = toString().padStart(2, '0')

/** [offset] medido quando a hora do aparelho era [deviceEpochSeconds] (segundos desde a época). */
data class ClockReading(val offset: Long, val deviceEpochSeconds: Long)

/**
 * Ajustes do cofre. Cada troca grava pelo repositório e devolve false se não gravou (a tela avisa); a captura
 * de tela só muda no sistema depois de gravada, para o que o usuário vê e o que fica salvo não divergirem.
 */
class SettingsState(
    private val repo: VaultRepository,
    private val platform: Platform,
    /** Segundos desde a época. */
    private val clock: () -> Long,
) {
    private val _clockReading = MutableStateFlow<ClockReading?>(null)

    /** A última leitura da hora de rede; null quando o aparelho não sabe ou a leitura falhou (a linha some). */
    val clockReading: StateFlow<ClockReading?> = _clockReading

    /** Sem nome de versão (o sistema devolve null) mostra "?". */
    val appVersion get() = platform.appVersion.ifBlank { "?" }

    fun openDateSettings() = platform.clockSettings.openDateSettings()

    fun clockTime(epochSeconds: Long) = timeOfDay(epochSeconds, platform.clockSettings.utcOffsetSeconds(epochSeconds))

    // Fora da thread principal: a leitura da hora de rede passa pelo sistema. Uma falha do sistema vira "sem leitura".
    suspend fun refreshClock() {
        _clockReading.value = withContext(Dispatchers.Default) {
            try {
                platform.networkTime.offsetSeconds()?.let { ClockReading(it, clock()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    /** "Último: hoje às 09:12 · 12 contas" (frame 6.1), ou null quando nunca houve backup. */
    fun lastBackup(settings: VaultSettings): String? {
        val at = settings.lastBackupAt ?: return null
        val now = clock()
        val offset = platform.clockSettings
        val shifted = at + offset.utcOffsetSeconds(at)
        val today = (now + offset.utcOffsetSeconds(now)).floorDiv(DAY_SECONDS)
        val day = shifted.floorDiv(DAY_SECONDS)
        val whenText = when (day) {
            today -> "hoje"
            today - 1 -> "ontem"
            else -> BackupFile.civilDate(day)
        }
        val time = timeOfDay(at, offset.utcOffsetSeconds(at)).take(5)
        val accounts = settings.lastBackupAccounts?.let { " · ${accountsLabel(it)}" }.orEmpty()
        return "Último: $whenText às $time$accounts"
    }

    suspend fun setBlockScreenshots(on: Boolean): Boolean = save({ it.copy(blockScreenshots = on) }) {
        platform.screenSecurity.setBlockScreenshots(on)
    }

    suspend fun setClipboardClearSeconds(seconds: Int): Boolean = save({ it.copy(clipboardClearSeconds = seconds) })

    suspend fun setLockAfterSeconds(seconds: Int): Boolean = save({ it.copy(lockAfterSeconds = seconds) })

    private suspend fun save(
        change: (VaultSettings) -> VaultSettings,
        applied: () -> Unit = {},
    ): Boolean = try {
        repo.updateSettings(change)
        applied()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}
