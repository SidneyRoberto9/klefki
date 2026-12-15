package dev.sid.klefki.ui.screens.settings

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

/** A linha "Sincronia do relógio": [value] vai à direita, [warn] a pinta de aviso e troca o apoio por quem está errado. */
internal data class ClockRow(val value: String, val supporting: String, val warn: Boolean)

private const val CLOCK_WARN_SECONDS = 15

/** [offset] é a hora de rede menos a do aparelho: positivo = o aparelho está atrasado. */
internal fun clockRow(offset: Long): ClockRow {
    val size = abs(offset)
    if (size < CLOCK_WARN_SECONDS) return ClockRow("ok · ±$size s", "Comparado à hora de rede", warn = false)
    val behind = offset > 0
    return ClockRow(
        value = "${if (behind) "-" else "+"}$size s",
        supporting = if (behind) "Relógio do aparelho atrasado" else "Relógio do aparelho adiantado",
        warn = true,
    )
}

/**
 * Ajustes do cofre. Cada troca grava pelo repositório e devolve false se não gravou (a tela avisa); a captura
 * de tela só muda no sistema depois de gravada, para o que o usuário vê e o que fica salvo não divergirem.
 */
class SettingsState(private val repo: VaultRepository, private val platform: Platform) {
    private val _clockOffset = MutableStateFlow<Long?>(null)

    /** Hora de rede menos a do aparelho, em segundos; null quando o aparelho não sabe (a linha some). */
    val clockOffset: StateFlow<Long?> = _clockOffset

    val appVersion get() = platform.appVersion

    // Fora da thread principal: a leitura da hora de rede passa pelo sistema.
    suspend fun refreshClock() {
        _clockOffset.value = withContext(Dispatchers.Default) { platform.networkTime.offsetSeconds() }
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
        repo.updateSettings(change(repo.vault.value.settings))
        applied()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}
