package dev.sid.klefki.ui.screens.account

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.platform.Platform
import dev.sid.klefki.ui.components.accountDisplayName
import dev.sid.klefki.vault.Diagnostics
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** Como a conta é chamada nas confirmações e recados: serviço, senão o nome da conta, senão "Conta sem nome". */
internal val Account.displayName: String
    get() = accountDisplayName(issuer, label)

/** Conta excluída que o Desfazer ainda devolve, no [index] onde estava. */
data class DeletedAccount(val account: Account, val index: Int)

/** Um bloco da tela Reordenar: as contas de um grupo ([group]), ou as soltas (null), na ordem em que a lista de códigos as mostra. */
data class ReorderBlock(val group: Group?, val ids: List<String>, val pinned: Boolean = false)

/**
 * As fixadas, os grupos na ordem do cofre e depois as soltas (inclui as de um grupo que não existe mais), como a lista
 * de códigos; bloco vazio fica de fora.
 */
internal fun Vault.reorderBlocks(): List<ReorderBlock> {
    val groupIds = groups.mapTo(HashSet()) { it.id }
    val (pinned, rest) = accounts.partition { it.pinned }
    val blocks = groups.map { g -> ReorderBlock(g, rest.filter { it.groupId == g.id }.map { it.id }) }
    val loose = rest.filter { it.groupId == null || it.groupId !in groupIds }.map { it.id }
    return (listOf(ReorderBlock(null, pinned.map { it.id }, pinned = true)) + blocks + ReorderBlock(null, loose)).filter { it.ids.isNotEmpty() }
}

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

    /** A pessoa mexeu em algum campo (o que a nuvem muda por baixo da tela não conta). */
    val touched: Boolean get() = issuerTouched || labelTouched || nicknameTouched

    internal val issuerTouched get() = issuer != original.issuer
    internal val labelTouched get() = label != original.label
    internal val nicknameTouched get() = nickname != original.nickname.orEmpty()

    /** O mesmo formulário sobre a conta como ela está agora: o que a pessoa não digitou acompanha a mudança de fundo. */
    fun rebase(now: Account): EditForm = EditForm(
        now,
        issuer = if (issuerTouched) issuer else now.issuer,
        label = if (labelTouched) label else now.label,
        nickname = if (nicknameTouched) nickname else now.nickname.orEmpty(),
    )

    /** Salvar fica ligado só com o serviço nomeado e algo diferente do que já está salvo. */
    val canSave: Boolean get() = !issuerMissing && changed
}

/** Ações da conta sobre o cofre: editar, excluir (com desfazer), reordenar e pedir a digital para mostrar o segredo. */
class AccountState(private val repo: VaultRepository, private val platform: Platform, private val diagnostics: Diagnostics? = null) {
    /** Recado "Conta X excluída" com Desfazer; vive aqui para sobreviver à volta à lista (ela pode nem estar composta). */
    val deleted = MutableStateFlow<DeletedAccount?>(null)

    // Exclusões anteriores ainda desfazíveis: ao desfazer a última, a anterior volta a ser oferecida.
    private val earlier = ArrayDeque<DeletedAccount>()

    /** Conta sendo excluída: a lista usa isto para escolher a saída de 200 ms da linha. */
    val deleting = MutableStateFlow<String?>(null)

    // Todas as ações gravam no cofre; false quando ele recusa (segredo inválido) ou não grava, e a tela mostra o erro.
    private suspend fun attempt(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        diagnostics?.record("conta", e)
        false
    }

    suspend fun save(form: EditForm): Boolean = attempt {
        repo.updateAccount(form.original.id) {
            // Só o que a pessoa mexeu: o resto fica como está agora (uma fusão da nuvem pode tê-lo mudado).
            it.copy(
                issuer = if (form.issuerTouched) form.issuer.trim() else it.issuer,
                label = if (form.labelTouched) form.label.trim() else it.label,
                nickname = if (form.nicknameTouched) form.nickname.trim().ifEmpty { null } else it.nickname,
            )
        }
    }

    suspend fun delete(id: String): Boolean = attempt {
        val index = repo.vault.value.accounts.indexOfFirst { it.id == id }
        val account = repo.vault.value.accounts[index]
        deleting.value = id
        try {
            delay(DELETE_LEAD_MILLIS)
            repo.trash(id)
            deleted.value?.let { earlier.addLast(it) }
            deleted.value = DeletedAccount(account, index)
        } finally {
            deleting.value = null
        }
    }

    /** Lixeira: devolve a conta à lista (no fim). */
    suspend fun restore(id: String): Boolean = attempt { repo.restoreFromTrash(id) }

    /** Lixeira: apaga de vez (marca de apagado, como antes da lixeira). */
    suspend fun deleteForever(id: String): Boolean = attempt { repo.delete(id) }

    suspend fun emptyTrash(): Boolean = attempt { repo.emptyTrash() }

    /** Tira [origin] dos sites ligados à conta; grava na hora, sem depender de "Salvar". */
    suspend fun removeSite(id: String, origin: String): Boolean = attempt { repo.removeSite(id, origin) }

    suspend fun undoDelete(notice: DeletedAccount): Boolean = attempt {
        repo.restoreFromTrash(notice.account.id, notice.index)
        if (deleted.value == notice) deleted.value = earlier.removeLastOrNull()
    }

    /**
     * Grava a nova ordem de [id] dentro do seu bloco: [blockOrder] são os ids do bloco já na ordem desejada. A conta
     * fica logo antes da vizinha de baixo (primeira do bloco) ou logo depois da de cima, na ordem do cofre; assim
     * nunca sai do bloco nem muda de grupo.
     */
    suspend fun reorder(id: String, blockOrder: List<String>): Boolean = attempt {
        val at = blockOrder.indexOf(id)
        if (at < 0 || blockOrder.size < 2) error("A conta não está no bloco.")
        // Fica colada à vizinha do bloco: antes da primeira, ou logo depois da que vem antes dela.
        if (at == 0) repo.moveNextTo(id, blockOrder[1], after = false) else repo.moveNextTo(id, blockOrder[at - 1], after = true)
    }

    suspend fun setPinned(id: String, pinned: Boolean): Boolean = attempt { repo.setPinned(id, pinned) }

    /** [groupId] null tira a conta do grupo em que está. */
    suspend fun moveToGroup(id: String, groupId: String?): Boolean = attempt {
        if (groupId != null) repo.updateGroupMembers(groupId) { it + id } else repo.updateAccount(id) { it.copy(groupId = null) }
    }

    /** Mostrar o segredo pede a digital de novo a cada vez, mesmo com o app já desbloqueado. */
    suspend fun authenticate(account: Account): AuthResult =
        platform.biometric.authenticate("Ver segredo do ${account.displayName}", "Confirme com a digital ou o PIN")

    fun clear() {
        earlier.clear()
        deleted.value = null
    }
}

/** Tempo para a lista receber [AccountState.deleting] antes de a linha sair. */
private const val DELETE_LEAD_MILLIS = 32L
