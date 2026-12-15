package dev.sid.klefki.ui.screens.groups

import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.ui.screens.codes.fold
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.flow.MutableStateFlow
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

/** Ações de grupo sobre o cofre. Todas gravam pelo repositório; a lista reage ao `vault`. */
@OptIn(ExperimentalUuidApi::class)
class GroupsState(private val repo: VaultRepository) {
    val notice = MutableStateFlow<GroupNotice?>(null)

    /** Cria (editId == null) ou edita; [accountIds] é a lista completa de membros. Editar mantém aberto/fechado. */
    suspend fun save(editId: String?, name: String, accountIds: List<String>) {
        val trimmed = name.trim()
        val existing = editId?.let { id -> repo.vault.value.groups.firstOrNull { it.id == id } }
        val group = existing?.copy(name = trimmed) ?: Group(Uuid.random().toString(), trimmed)
        val previous = repo.vault.value.accounts
            .filter { it.id in accountIds && it.groupId != null && it.groupId != group.id }
            .associate { it.id to it.groupId!! }
        repo.upsertGroup(group, accountIds)
        if (existing == null) notice.value = GroupNotice("Grupo $trimmed criado", group.id, previous)
    }

    suspend fun rename(id: String, name: String) {
        val group = repo.vault.value.groups.firstOrNull { it.id == id } ?: return
        val ids = repo.vault.value.accounts.filter { it.groupId == id }.map { it.id }
        repo.upsertGroup(group.copy(name = name.trim()), ids)
    }

    suspend fun delete(id: String) = repo.deleteGroup(id)

    suspend fun toggle(id: String) {
        val group = repo.vault.value.groups.firstOrNull { it.id == id } ?: return
        repo.setGroupExpanded(id, !group.expanded)
    }

    suspend fun acceptSuggestion(suggestion: GroupSuggestion) {
        val vault = repo.vault.value
        val groupIds = vault.groups.mapTo(HashSet()) { it.id }
        val key = suggestion.issuer.fold()
        val ids = vault.accounts
            .filter { (it.groupId == null || it.groupId !in groupIds) && it.issuer.fold() == key }
            .map { it.id }
        save(null, suggestion.issuer, ids)
    }

    suspend fun dismissSuggestion() = repo.updateSettings(repo.vault.value.settings.copy(groupSuggestionDismissed = true))

    // Apaga o grupo novo e devolve cada conta movida ao grupo de origem (se ele ainda existe; as demais ficam soltas).
    suspend fun undo(notice: GroupNotice) {
        repo.deleteGroup(notice.groupId)
        for ((oldId, moved) in notice.previous.entries.groupBy({ it.value }, { it.key })) {
            val vault = repo.vault.value
            val old = vault.groups.firstOrNull { it.id == oldId } ?: continue
            val members = vault.accounts.filter { it.groupId == oldId }.map { it.id }
            repo.upsertGroup(old, members + moved)
        }
        if (this.notice.value == notice) this.notice.value = null
    }

    fun clearNotice() {
        notice.value = null
    }
}
