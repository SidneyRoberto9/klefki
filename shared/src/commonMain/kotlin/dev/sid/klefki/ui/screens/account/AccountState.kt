package dev.sid.klefki.ui.screens.account

import dev.sid.klefki.model.Account
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.ui.components.UNNAMED_ACCOUNT
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

/** Como a conta é chamada nas confirmações e recados: serviço, senão o nome da conta, senão "Conta sem nome". */
internal val Account.displayName: String
    get() = issuer.ifBlank { label }.ifBlank { UNNAMED_ACCOUNT }

/** Conta excluída que o Desfazer ainda devolve, no [index] onde estava. */
data class DeletedAccount(val account: Account, val index: Int)

/** Os três campos editáveis da conta (o segredo não é); [original] é a conta como estava ao abrir a tela. */
data class EditForm(
    val original: Account,
    val issuer: String = original.issuer,
    val label: String = original.label,
    val nickname: String = original.nickname.orEmpty(),
) {
    val issuerMissing: Boolean get() = issuer.isBlank()

    private val changed: Boolean
        get() = issuer.trim() != original.issuer || label.trim() != original.label || nickname.trim() != original.nickname.orEmpty()

    /** Salvar fica ligado só com o serviço nomeado e algo diferente do que já está salvo. */
    val canSave: Boolean get() = !issuerMissing && changed
}

/** Ações da conta sobre o cofre: editar, excluir (com desfazer), reordenar e pedir a digital para mostrar o segredo. */
class AccountState(private val repo: VaultRepository, private val platform: Platform) {
    /** Recado "Conta X excluída" com Desfazer; vive aqui para sobreviver à volta à lista (ela pode nem estar composta). */
    val deleted = MutableStateFlow<DeletedAccount?>(null)

    /** false quando o cofre não aceita a conta (segredo inválido) ou não grava; a tela mostra o erro. */
    suspend fun save(form: EditForm): Boolean {
        val current = repo.vault.value.accounts.firstOrNull { it.id == form.original.id } ?: return false
        val next = current.copy(
            issuer = form.issuer.trim(),
            label = form.label.trim(),
            nickname = form.nickname.trim().ifEmpty { null },
        )
        return try {
            repo.update(next)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    suspend fun delete(id: String) {
        val index = repo.vault.value.accounts.indexOfFirst { it.id == id }
        if (index < 0) return
        val account = repo.vault.value.accounts[index]
        repo.delete(id)
        deleted.value = DeletedAccount(account, index)
    }

    suspend fun undoDelete(notice: DeletedAccount) {
        repo.undelete(notice.account, notice.index)
        if (deleted.value == notice) deleted.value = null
    }

    suspend fun move(id: String, toIndex: Int) = repo.move(id, toIndex)

    /** Mostrar o segredo pede a digital de novo a cada vez, mesmo com o app já desbloqueado. */
    suspend fun authenticate(account: Account): AuthResult =
        platform.biometric.authenticate("Ver segredo do ${account.displayName}", "Confirme com a digital ou o PIN")

    fun clear() {
        deleted.value = null
    }
}
