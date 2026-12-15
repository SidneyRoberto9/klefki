package dev.sid.klefki.ui.screens.backup

import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.ui.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Menor senha aceita no backup (frame 6.2: "12 caracteres ou mais"). */
internal const val MIN_PASSWORD = 12

/** O que a validação das duas senhas diz ao formulário de exportar. [progress] vai de 0 a 1 na barra de força. */
internal data class PasswordCheck(val progress: Float, val strong: Boolean, val hint: String, val mismatch: Boolean, val canExport: Boolean)

/**
 * A confirmação só é um erro quando deixa de ser o começo da senha: enquanto o usuário ainda digita ela é só curta
 * (o botão segue desligado, a dica diz "Repita a senha").
 */
internal fun checkPasswords(password: String, confirm: String): PasswordCheck {
    val strong = password.length >= MIN_PASSWORD
    return PasswordCheck(
        progress = (password.length.toFloat() / MIN_PASSWORD).coerceAtMost(1f),
        strong = strong,
        hint = if (strong) "Senha forte" else "${password.length} de $MIN_PASSWORD caracteres",
        mismatch = !password.startsWith(confirm),
        canExport = strong && confirm == password,
    )
}

internal const val EXPORT_FAILED = "Não foi possível salvar o backup. Confira o espaço do aparelho e tente de novo."

private const val BACKUP_MIME = "application/octet-stream"

sealed interface ExportUi {
    /** O formulário; [error] é o motivo da última tentativa que falhou. */
    data class Form(val error: String?) : ExportUi

    data object Saving : ExportUi

    data class Saved(val fileName: String, val accounts: Int, val bytes: Int) : ExportUi
}

/**
 * Exportar backup (frames 6.2 e 6.4). Vive só enquanto a tela vive: a senha entra por [export] e não fica guardada aqui.
 * O seletor de arquivos roda dentro de [AppState.external], para ir e voltar dele não bloquear o app.
 */
class ExportState(private val app: AppState) {
    private val _ui = MutableStateFlow<ExportUi>(ExportUi.Form(null))
    val ui: StateFlow<ExportUi> = _ui

    val accounts: Int get() = app.repo.vault.value.accounts.size

    val canExport: Boolean get() = accounts > 0

    /** O nome leva a data do fuso do aparelho. */
    val fileName: String
        get() {
            val now = app.clock()
            return BackupFile.suggestedName(now + app.platform.clockSettings.utcOffsetSeconds(now))
        }

    suspend fun export(password: String) {
        if (_ui.value == ExportUi.Saving) return
        _ui.value = ExportUi.Saving
        var next: ExportUi = ExportUi.Form(null)
        try {
            val vault = app.repo.vault.value
            val name = fileName
            val bytes = BackupFile.write(vault, password)
            val saved = app.external { app.platform.files.save(name, BACKUP_MIME, bytes) }
            if (saved) {
                remember(vault.accounts.size)
                next = ExportUi.Saved(name, vault.accounts.size, bytes.size)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            next = ExportUi.Form(EXPORT_FAILED)
        } finally {
            _ui.value = next
        }
    }

    // O arquivo já está salvo: se o cofre não conseguir anotar, só a linha "Último: …" dos ajustes fica desatualizada.
    private suspend fun remember(accounts: Int) {
        try {
            app.repo.updateSettings { it.copy(lastBackupAt = app.clock(), lastBackupAccounts = accounts) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Unit
        }
    }
}
