package dev.sid.klefki.ui.screens.backup

import dev.sid.klefki.backup.BackupError
import dev.sid.klefki.backup.BackupFile
import dev.sid.klefki.backup.ImportError
import dev.sid.klefki.backup.ImportReport
import dev.sid.klefki.backup.ImportSource
import dev.sid.klefki.backup.Importers
import dev.sid.klefki.model.Vault
import dev.sid.klefki.platform.FileTooLargeException
import dev.sid.klefki.platform.PickedFile
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.screens.add.displayName
import dev.sid.klefki.vault.LoadResult
import dev.sid.klefki.vault.QuarantineFailed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val ANY_FILE = "*/*"
internal const val QUARANTINE_NAME = "Cópia guardada do cofre"
private const val QUARANTINE_UNREADABLE = "Não foi possível ler a cópia guardada."
private const val RESTORE_FAILED = "Não foi possível restaurar o backup."
internal const val COPY_FAILED = "Não foi possível guardar uma cópia das contas atuais antes de trocá-las. Libere espaço no aparelho e tente de novo. Nada foi alterado."
private const val BYTES_PER_MB = 1024 * 1024
private const val CANNOT_OPEN = "Não foi possível abrir o arquivo. Tente de novo ou escolha outro."
private const val IMPORT_FAILED = "Não foi possível salvar as contas."

/**
 * Importar (frames 6.3 e 6.5). Vive só enquanto a tela vive e nunca guarda a senha: ela entra por [openBackup].
 * Os seletores de arquivo rodam em [AppState.external]. [recovering] = o cofre não pôde ser lido e só o backup do
 * Klefki (aplicado com `restore` depois da confirmação) ou a nuvem (tela própria) saem disso. Contas vindas de um QR
 * de migração ([AppState.pendingImport]) são consumidas aqui e abrem direto a prévia.
 */
class ImportState(private val app: AppState) {
    private val repo = app.repo

    val recovering: Boolean = !repo.writable

    private val _ui = MutableStateFlow<ImportUi>(ImportUi.Sources)
    val ui: StateFlow<ImportUi> = _ui

    private var cancelRequested = false
    private var restoring: Pair<Vault, PickedFile>? = null
    private var applying = false

    init {
        app.pendingImport?.let { report ->
            app.pendingImport = null
            _ui.value = preview(ImportKind.Google, null, report)
        }
    }

    private val _hasQuarantine = MutableStateFlow(false)

    /** Há uma cópia do cofre, guardada ao trocá-lo, que ainda abre: a lista de origens oferece recuperá-la. */
    val hasQuarantine: StateFlow<Boolean> = _hasQuarantine

    suspend fun checkQuarantine() {
        _hasQuarantine.value = repo.quarantinedVault() != null
    }

    /** "Cópia guardada do cofre": com o cofre ilegível (ou vazio) ela o substitui depois da confirmação; com contas, vai para a prévia como um backup. */
    suspend fun recoverQuarantine() {
        if (_ui.value != ImportUi.Sources) return
        val vault = repo.quarantinedVault()
        val file = PickedFile(QUARANTINE_NAME, ByteArray(0))
        when {
            vault == null -> _ui.value = ImportUi.Invalid(QUARANTINE_UNREADABLE, null)
            vault.accounts.isEmpty() -> _ui.value = ImportUi.Invalid(ImportError.Empty.message.orEmpty(), null)
            !recovering && holdsData() -> _ui.value = preview(ImportKind.Klefki, QUARANTINE_NAME, Importers.report(vault))
            recovering -> {
                restoring = vault to file
                _ui.value = ImportUi.ConfirmReplace(QUARANTINE_NAME, restoring = false, mayBeIntact = repo.locked == LoadResult.Unavailable)
            }
            else -> restore(vault, file)
        }
    }

    suspend fun pick(kind: ImportKind) {
        if (_ui.value != ImportUi.Sources) return
        when (kind) {
            ImportKind.Klefki -> choose()?.let { file ->
                _ui.value = BackupFile.check(file.bytes).fold(
                    onSuccess = { ImportUi.Password(file, wrong = false) },
                    onFailure = { ImportUi.Invalid(it.message.orEmpty(), file) },
                )
            }
            ImportKind.Aegis -> choose()?.let { file -> show(Importers.read(ImportSource.Json(file.bytes)), ImportKind.Aegis, file) }
            ImportKind.OtpAuth -> _ui.value = ImportUi.Paste(null)
            ImportKind.Google -> Unit
        }
    }

    // null: o usuário cancelou, ou o arquivo não pôde ser lido (aí a tela já mostra o motivo, que não é o formato).
    private suspend fun choose(): PickedFile? = try {
        app.external { app.platform.files.open(listOf(ANY_FILE)) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: FileTooLargeException) {
        _ui.value = ImportUi.Invalid("O arquivo é grande demais. O limite é de ${e.maxBytes / BYTES_PER_MB} MB.", null)
        null
    } catch (e: Exception) {
        _ui.value = ImportUi.Invalid(CANNOT_OPEN, null)
        null
    }

    // A lixeira também é dado: só um cofre sem contas e sem lixeira pode ser trocado sem perguntar.
    private fun holdsData() = repo.vault.value.let { it.accounts.isNotEmpty() || it.trash.isNotEmpty() }

    private fun preview(kind: ImportKind, fileName: String?, report: ImportReport) = ImportUi.Preview(
        kind, fileName,
        report.accounts.map { p -> repo.isDuplicate(p).let { PreviewRow(p, duplicate = it, selected = !it) } },
        skipped = report.skipped,
    )

    private fun show(result: Result<ImportReport>, kind: ImportKind, file: PickedFile) {
        _ui.value = result.fold(
            onSuccess = { preview(kind, file.name, it) },
            onFailure = { ImportUi.Invalid(it.message.orEmpty(), file) },
        )
    }

    suspend fun readPasted(text: String) {
        _ui.value = Importers.read(ImportSource.OtpAuthList(text)).fold(
            onSuccess = { preview(ImportKind.OtpAuth, null, it) },
            onFailure = { ImportUi.Paste(it.message) },
        )
    }

    /** Abre o backup escolhido com [password]. Com o cofre vazio (ou ilegível) o backup inteiro é restaurado; senão vai para a prévia. */
    suspend fun openBackup(password: String) {
        val step = _ui.value as? ImportUi.Password ?: return
        val file = step.file
        if (!recovering && holdsData()) {
            Importers.read(ImportSource.KlefkiBackup(file.bytes, password)).fold(
                onSuccess = { _ui.value = preview(ImportKind.Klefki, file.name, it) },
                onFailure = { _ui.value = rejected(it, file) },
            )
            return
        }
        BackupFile.read(file.bytes, password).fold(
            onSuccess = { vault ->
                when {
                    vault.accounts.isEmpty() -> _ui.value = ImportUi.Invalid(ImportError.Empty.message.orEmpty(), file)
                    recovering -> {
                        restoring = vault to file
                        _ui.value = ImportUi.ConfirmReplace(file.name, restoring = false, mayBeIntact = repo.locked == LoadResult.Unavailable)
                    }
                    else -> restore(vault, file)
                }
            },
            onFailure = { _ui.value = rejected(it, file) },
        )
    }

    private fun rejected(error: Throwable, file: PickedFile): ImportUi =
        if (error is BackupError.WrongPassword) ImportUi.Password(file, wrong = true) else ImportUi.Invalid(error.message.orEmpty(), file)

    suspend fun confirmReplace() {
        val (vault, file) = restoring ?: return
        if (applying) return
        applying = true
        _ui.value = (_ui.value as? ImportUi.ConfirmReplace ?: ImportUi.ConfirmReplace(file.name, restoring = true)).copy(restoring = true)
        try {
            restore(vault, file)
        } finally {
            applying = false
        }
    }

    /** Não vale enquanto a restauração grava: a janela some só quando ela termina. */
    fun cancelReplace() {
        if (applying) return
        restoring = null
        _ui.value = ImportUi.Sources
    }

    private suspend fun restore(vault: Vault, file: PickedFile) {
        // O arquivo traz os ajustes dele e apagaria o "não perguntar de novo" do cofre: a marca atravessa a restauração.
        val kept = vault.copy(settings = vault.settings.copy(cloudAskDismissed = vault.settings.cloudAskDismissed || repo.vault.value.settings.cloudAskDismissed))
        try {
            repo.restore(kept)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.value = ImportUi.Invalid(
                when (e) {
                    is IllegalArgumentException -> e.message.orEmpty()
                    is QuarantineFailed -> COPY_FAILED
                    else -> RESTORE_FAILED
                },
                file,
            )
            return
        }
        restoring = null
        // FLAG_SECURE nasce ligado; o ajuste do backup passa a valer, como depois de desbloquear.
        app.platform.screenSecurity.setBlockScreenshots(repo.vault.value.settings.blockScreenshots)
        // A lista pergunta "Guardar na nuvem também?" (frame 6.5): só com a nuvem desligada e uma vez.
        if (repo.vault.value.cloud?.enabled != true && !repo.vault.value.settings.cloudAskDismissed) {
            app.cloudUi.askToKeepInCloud(repo.vault.value.accounts.size)
        }
        if (recovering) {
            // Bloquear enquanto gravava derrubou esta tela: não reabre os códigos por cima do bloqueio.
            if (app.route.value == Route.Import) app.openCodes()
        } else {
            _ui.value = ImportUi.Done(ImportKind.Klefki, file.name, repo.vault.value.accounts.size, 0)
        }
    }

    fun toggle(index: Int) {
        val p = _ui.value as? ImportUi.Preview ?: return
        val row = p.rows.getOrNull(index)?.takeUnless { it.duplicate } ?: return
        _ui.value = p.copy(rows = p.rows.mapIndexed { i, r -> if (i == index) row.copy(selected = !row.selected) else r })
    }

    /** Grava uma conta de cada vez, para a tela mostrar o andamento e o Cancelar parar no meio sem perder o que já entrou. */
    suspend fun importSelected() {
        val p = _ui.value as? ImportUi.Preview ?: return
        val chosen = p.rows.filter { it.selected }
        if (chosen.isEmpty()) return
        cancelRequested = false
        var added = 0
        var duplicates = 0
        try {
            for ((i, row) in chosen.withIndex()) {
                if (cancelRequested) break
                _ui.value = ImportUi.Importing(i, chosen.size, row.account.displayName)
                val result = repo.importAccounts(listOf(row.account))
                added += result.added
                duplicates += result.skippedDuplicates
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.value = p.copy(rows = p.rows.map { r -> repo.isDuplicate(r.account).let { r.copy(duplicate = it, selected = r.selected && !it) } }, error = IMPORT_FAILED)
            return
        }
        _ui.value = ImportUi.Done(p.kind, p.fileName, added, p.duplicates + duplicates, p.skipped)
    }

    fun cancelImport() {
        cancelRequested = true
    }

    /** Voltar dentro da tela: true quando desfez um passo; false deixa a tela sair (a casca desempilha). */
    fun back(): Boolean = when (val current = _ui.value) {
        ImportUi.Sources, is ImportUi.Done -> false
        is ImportUi.Preview -> if (current.kind == ImportKind.Google) false else toSources()
        is ImportUi.Importing -> {
            cancelImport()
            true
        }
        is ImportUi.ConfirmReplace -> {
            cancelReplace()
            true
        }
        else -> toSources()
    }

    private fun toSources(): Boolean {
        _ui.value = ImportUi.Sources
        return true
    }

    /** "Ver contas": volta à lista. */
    fun finish() {
        app.popTo(Route.Codes)
    }
}
