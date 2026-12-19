package dev.sid.klefki.ui.screens.backup

import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.ui.AUTH_FAILED
import dev.sid.klefki.ui.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val AUTH_TITLE = "Exportar backup"
private const val AUTH_SUBTITLE = "Confirme que é você para exportar todas as contas."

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
            // Sem a confirmação nada é cifrado nem gravado. Cancelar volta ao formulário em silêncio; uma falha do sistema o avisa.
            val auth = app.reauthenticate(AUTH_TITLE, AUTH_SUBTITLE)
            if (auth != AuthResult.Success) {
                if (auth is AuthResult.Error) next = ExportUi.Form(AUTH_FAILED)
                return
            }
            val vault = app.repo.vault.value
            val name = fileName
            val bytes = BackupFile.write(vault, password)
            val saved = app.external { app.platform.files.save(name, BACKUP_MIME, bytes) }
            if (saved) {
                // Provedores de arquivo podem truncar ou corromper em silêncio: só vale o que a leitura de volta decifra.
                try {
                    val back = BackupFile.read(app.platform.files.readSaved(), password).getOrThrow()
                    check(back.accounts.size == vault.accounts.size) { "Backup read back with a different account count." }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Um backup que não se lê de volta não pode ficar na pasta do usuário parecendo bom.
                    withContext(NonCancellable) { runCatching { app.platform.files.deleteSaved() } }
                    throw e
                }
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
