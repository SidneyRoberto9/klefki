package dev.sid.klefki.ui.screens.groups

import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.ui.screens.codes.fold
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import dev.sid.klefki.vault.Diagnostics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private const val SUGGESTION_MIN = 5

/** [count] contas do mesmo [issuer] soltas na lista (fora de qualquer grupo). */
data class GroupSuggestion(val issuer: String, val count: Int) {
    val text get() = "$count contas do $issuer estão soltas na lista"
}

/**
 * Recado "Grupo X criado" com Desfazer; vive aqui para sobreviver à troca de tela (a lista pode nem estar
 * composta). [previous] guarda de onde cada conta veio (id da conta -> id do grupo antigo) só para as que
 * já estavam em outro grupo, para o Desfazer devolvê-las.
 */
data class GroupNotice(val text: String, val groupId: String, val previous: Map<String, String> = emptyMap())

/** O emissor com mais contas soltas (a partir de 5), ou null se não há, ou se a sugestão já foi dispensada. */
internal fun groupSuggestion(vault: Vault): GroupSuggestion? {
    if (vault.settings.groupSuggestionDismissed) return null
    val groupIds = vault.groups.mapTo(HashSet()) { it.id }
    val best = vault.accounts
        .filter { it.groupId == null || it.groupId !in groupIds }
        .groupBy { it.issuer.fold() }
        .values
        .filter { it.size >= SUGGESTION_MIN }
        .maxByOrNull { it.size } ?: return null
    return GroupSuggestion(best.first().issuer.trim(), best.size)
}

private const val SAVE_FAILED = "Não foi possível salvar o grupo."
private const val UPDATE_FAILED = "Não foi possível atualizar o grupo."
private const val DELETE_FAILED = "Não foi possível excluir o grupo."
private const val UNDO_FAILED = "Não foi possível desfazer."

/**
 * Ações de grupo sobre o cofre. Todas gravam pelo repositório; a lista reage ao `vault`. Cada uma devolve false
 * quando o cofre não grava, depois de avisar por [onFailure] (o recado que a lista de códigos mostra): a falha de
 * disco nunca derruba a corrotina da tela que chamou.
 */
@OptIn(ExperimentalUuidApi::class)
class GroupsState(
    private val repo: VaultRepository,
    private val diagnostics: Diagnostics? = null,
    private val onFailure: (String) -> Unit = {},
) {
    val notice: StateFlow<GroupNotice?> get() = _notice

    private val _notice = MutableStateFlow<GroupNotice?>(null)

    private suspend fun attempt(failure: String, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        diagnostics?.record("grupo", e)
        onFailure(failure)
        false
    }

    /** Cria (editId == null) ou edita; [accountIds] é a lista completa de membros. Editar mantém aberto/fechado. */
    suspend fun save(editId: String?, name: String, accountIds: List<String>): Boolean = attempt(SAVE_FAILED) {
        val trimmed = name.trim()
        if (editId != null && repo.vault.value.groups.any { it.id == editId }) {
            repo.updateGroup(editId, members = { accountIds }, change = { it.copy(name = trimmed) })
            return@attempt
        }
        val group = Group(Uuid.random().toString(), trimmed)
        val previous = repo.vault.value.accounts
            .filter { it.id in accountIds && it.groupId != null }
            .associate { it.id to it.groupId!! }
        repo.upsertGroup(group, accountIds)
        _notice.value = GroupNotice("Grupo $trimmed criado", group.id, previous)
    }

    suspend fun rename(id: String, name: String): Boolean = attempt(SAVE_FAILED) {
        repo.updateGroup(id, change = { it.copy(name = name.trim()) })
    }

    suspend fun delete(id: String): Boolean = attempt(DELETE_FAILED) { repo.deleteGroup(id) }

    suspend fun toggle(id: String): Boolean = attempt(UPDATE_FAILED) {
        repo.toggleGroupExpanded(id)
    }

    suspend fun acceptSuggestion(suggestion: GroupSuggestion): Boolean {
        val vault = repo.vault.value
        val groupIds = vault.groups.mapTo(HashSet()) { it.id }
        val key = suggestion.issuer.fold()
        val ids = vault.accounts
            .filter { (it.groupId == null || it.groupId !in groupIds) && it.issuer.fold() == key }
            .map { it.id }
        return save(null, suggestion.issuer, ids)
    }

    suspend fun dismissSuggestion(): Boolean = attempt(UPDATE_FAILED) {
        repo.updateSettings { it.copy(groupSuggestionDismissed = true) }
    }

    // Apaga o grupo novo e devolve cada conta movida ao grupo de origem (se ele ainda existe; as demais ficam soltas).
    // Se falha, o recado some junto: o Desfazer já não promete o que o cofre não fez.
    suspend fun undo(notice: GroupNotice): Boolean {
        val done = attempt(UNDO_FAILED) {
            repo.deleteGroup(notice.groupId)
            for ((oldId, moved) in notice.previous.entries.groupBy({ it.value }, { it.key })) {
                // O grupo de origem pode ter sumido: as contas ficam soltas.
                try {
                    repo.updateGroupMembers(oldId) { it + moved }
                } catch (e: NoSuchElementException) {
                    continue
                }
            }
        }
        if (_notice.value == notice) _notice.value = null
        return done
    }

    fun clearNotice() {
        _notice.value = null
    }
}
