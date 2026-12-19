package dev.sid.klefki.cloud

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.shared

object VaultMerge {
    private const val TOMBSTONE_SECONDS = 90L * 24 * 3600

    /** Quanto uma conta fica na lixeira antes de sumir de vez. */
    const val TRASH_SECONDS = 90L * 24 * 3600

    /** Quanto um carimbo pode estar à frente do relógio deste aparelho antes de ser tratado como fora de hora. */
    private const val MAX_AHEAD_SECONDS = 5L * 60

    /** Tira as marcas de apagado com mais de 90 dias em relação a [now] (segundos). */
    fun pruneTombstones(deleted: Map<String, Long>, now: Long): Map<String, Long> =
        deleted.filterValues { now - it <= TOMBSTONE_SECONDS }

    /**
     * Junta dois cofres sem perder conta: a união por id, o `updatedAt` maior vence (empate com conteúdo diferente: o de
     * valor maior campo a campo ([accountOrder]), o mesmo em todo aparelho, para todos convergirem; vale também para a ordem e os ajustes), e uma conta ou
     * grupo só sai se `deleted[id] >= updatedAt`. Fixar ([Account.pinned]) se funde à parte, pelo próprio carimbo.
     * Computadores, escolhas por site, nuvem, grupo aberto ou fechado e os
     * ajustes só deste aparelho (último backup, pergunta da nuvem) ficam os de [local].
     * "Agora" para as marcas de 90 dias é o carimbo mais recente dos dois cofres, para a fusão não depender do relógio;
     * um carimbo mais de 5 min à frente de [now] (o relógio deste aparelho) conta como [now] + 5 min, para um relógio
     * adiantado não apagar marcas reais. Quem vence cada conta continua sendo o carimbo real (ver [after]).
     */
    fun merge(local: Vault, remote: Vault, now: Long): Vault {
        val deleted = (local.deleted.keys + remote.deleted.keys).associateWith {
            maxOf(local.deleted[it] ?: 0L, remote.deleted[it] ?: 0L)
        }
        val expanded = local.groups.associate { it.id to it.expanded }
        val groups = newest(local.groups, remote.groups, { it.id }, { it.updatedAt }, groupOrder)
            .filter { !gone(deleted, it.id, it.updatedAt) }
            .map { g -> expanded[g.id]?.let { g.copy(expanded = it) } ?: g }
        val groupIds = groups.map { it.id }.toSet()
        val localAll = local.accounts + local.trash
        val remoteAll = remote.accounts + remote.trash
        val localById = localAll.associateBy { it.id }
        val remoteById = remoteAll.associateBy { it.id }
        val localBin = local.trash.mapTo(HashSet()) { it.id }
        val remoteBin = remote.trash.mapTo(HashSet()) { it.id }
        val (trash, accounts) = newest(localAll, remoteAll, { it.id }, { it.updatedAt }, accountOrder)
            .filter { !gone(deleted, it.id, it.updatedAt) }
            .map { a -> pin(a, localById[a.id], remoteById[a.id]) }
            .map { if (it.groupId != null && it.groupId !in groupIds) it.copy(groupId = null) else it }
            .map { a -> binned(a, localById[a.id], remoteById[a.id], a.id in localBin, a.id in remoteBin) }
            .partition { it.second }
        val byId = accounts.associate { it.first.id to it.first }
        val (first, second) = if (wins(remote, local, { it.orderUpdatedAt }, vaultOrder)) remote to local else local to remote
        val order = (first.accounts.map { it.id } + second.accounts.map { it.id }).distinct()
        val newerSettings = if (wins(remote, local, { it.settingsUpdatedAt }, settingsOrder)) remote else local
        val latest = minOf(maxOf(local.latestStamp(), remote.latestStamp()), now + MAX_AHEAD_SECONDS)
        val merged = local.copy(
            version = maxOf(local.version, remote.version),
            accounts = order.mapNotNull { byId[it] },
            trash = trash.map { it.first }.sortedBy { it.id },
            groups = groups,
            settings = newerSettings.settings.normalized().copy(
                lastBackupAt = local.settings.lastBackupAt,
                lastBackupAccounts = local.settings.lastBackupAccounts,
                cloudAskDismissed = local.settings.cloudAskDismissed,
            ),
            deleted = deleted,
            orderUpdatedAt = maxOf(local.orderUpdatedAt, remote.orderUpdatedAt),
            settingsUpdatedAt = maxOf(local.settingsUpdatedAt, remote.settingsUpdatedAt),
        )
        return purgeTrash(merged, latest).let { it.copy(deleted = pruneTombstones(it.deleted, latest)) }
    }

    /**
     * Tira da lixeira o que entrou nela mais de 90 dias antes de [at] e deixa a marca de apagado
     * `max(updatedAt, entrada + 90 dias)`: o mesmo valor em todo aparelho, nunca abaixo da última edição. [at] vem de um
     * relógio sem verificação: um adiantado (que já editou) antecipa a limpeza em todos os aparelhos. Troca aceita.
     */
    fun purgeTrash(v: Vault, at: Long): Vault {
        val (expired, kept) = v.trash.partition { at - it.trashUpdatedAt > TRASH_SECONDS }
        if (expired.isEmpty()) return v
        val marks = expired.associate { it.id to maxOf(v.deleted[it.id] ?: Long.MIN_VALUE, it.updatedAt, it.trashUpdatedAt + TRASH_SECONDS) }
        return v.copy(trash = kept, deleted = v.deleted + marks)
    }

    /** "Agora" pelo conteúdo de [v] (o carimbo mais novo, no máximo 5 min à frente de [now]), como a fusão usa. */
    fun contentTime(v: Vault, now: Long): Long = minOf(v.latestStamp(), now + MAX_AHEAD_SECONDS)

    /**
     * Volta a [old] sem apagar o que nasceu depois: cada conta e grupo de [old] entra carimbado [after] o que [current]
     * tem para o mesmo id (edição ou marca de `deleted`, mesmo de um relógio adiantado), no lugar do atual de mesmo id e
     * sem a marca e fora da lixeira; o que só existe em [current] fica.
     */
    fun restoreVersion(current: Vault, old: Vault, now: Long): Vault {
        val groups = old.groups.map { it.copy(updatedAt = stampFor(current, it.id, now)) }
        val groupsById = groups.associateBy { it.id }
        val groupIds = groupsById.keys + current.groups.map { it.id }
        val currentById = (current.accounts + current.trash).associateBy { it.id }
        val restored = old.accounts.map {
            val mine = currentById[it.id]
            it.copy(
                updatedAt = stampFor(current, it.id, now),
                pinnedUpdatedAt = after(maxOf(it.pinnedUpdatedAt, mine?.pinnedUpdatedAt ?: Long.MIN_VALUE), now),
                trashUpdatedAt = after(maxOf(it.trashUpdatedAt, mine?.trashUpdatedAt ?: Long.MIN_VALUE), now),
                groupId = it.groupId?.takeIf { g -> g in groupIds },
            )
        }
        val restoredById = restored.associateBy { it.id }
        val kept = current.accounts.map { restoredById[it.id] ?: it }
        val keptIds = kept.map { it.id }.toSet()
        val currentGroupIds = current.groups.map { it.id }.toSet()
        return current.copy(
            accounts = kept + restored.filter { it.id !in keptIds },
            groups = current.groups.map { groupsById[it.id] ?: it } + groups.filter { it.id !in currentGroupIds },
            trash = current.trash.filter { it.id !in restoredById },
            deleted = current.deleted - restoredById.keys - groupsById.keys,
            orderUpdatedAt = after(current.orderUpdatedAt, now),
        )
    }

    /**
     * O carimbo de uma escrita local em [now] sobre o carimbo [previous] (`Long.MIN_VALUE`: nada antes): nunca abaixo de
     * [previous] + 1. Uma edição feita depois de ver o carimbo de outro aparelho vence mesmo com este relógio atrasado, e
     * um relógio adiantado só vence até alguém editar depois de ver o carimbo dele.
     */
    fun after(previous: Long, now: Long): Long = maxOf(now, minOf(previous, Long.MAX_VALUE - 1) + 1)

    /** [after] o carimbo mais novo que [v] tem para a conta ou o grupo [id]: a edição ou a marca de apagado. */
    fun stampFor(v: Vault, id: String, now: Long): Long = after(newestStamp(v, id), now)

    /**
     * A marca de apagado de [id] em [now]: o carimbo mais novo que [v] tem para ele, sem o + 1 de [after] (`gone` usa
     * `>=`). Assim uma edição feita sem ter visto a exclusão, carimbada [after] o mesmo valor, vence mesmo com os
     * relógios atrás desse carimbo, como venceria com relógios certos. Um carimbo em `Long.MAX_VALUE` (forjado) não sai
     * mais: nada passa dele.
     */
    fun deleteStamp(v: Vault, id: String, now: Long): Long = maxOf(now, newestStamp(v, id))

    private fun newestStamp(v: Vault, id: String) = maxOf(
        v.accounts.firstOrNull { it.id == id }?.updatedAt ?: Long.MIN_VALUE,
        v.trash.firstOrNull { it.id == id }?.updatedAt ?: Long.MIN_VALUE,
        v.groups.firstOrNull { it.id == id }?.updatedAt ?: Long.MIN_VALUE,
        v.deleted[id] ?: Long.MIN_VALUE,
    )

    /**
     * [a] e [b] diferem no que outro aparelho aproveita ([shared])? Decide se há o que enviar. A lixeira vencida e as marcas
     * de apagado dos dois são podadas pela regra da v0.3.1 (90 dias antes do carimbo mais novo dos dois, sem limite pelo
     * relógio): a decisão não depende do relógio deste aparelho, então dois aparelhos com relógios diferentes (ou um v0.3.1) não ficam
     * reenviando uma marca que um guarda e o outro já podou.
     */
    fun differs(a: Vault, b: Vault): Boolean {
        val latest = maxOf(a.latestStamp(), b.latestStamp())
        // A lista de grupos não tem carimbo de ordem, e a ordem das contas com o mesmo carimbo é um empate que a v0.3.1
        // resolve para o próprio lado: nos dois casos cada aparelho fica com a sua ordem, e ela não conta como mudança.
        val orderTie = a.orderUpdatedAt == b.orderUpdatedAt
        // A lixeira vencida sai pela mesma regra: um aparelho de relógio atrasado ainda a mostra, mas não a reenvia.
        fun Vault.view() = purgeTrash(shared(), latest).let {
            it.copy(
                accounts = if (orderTie) it.accounts.sortedBy { x -> x.id } else it.accounts,
                groups = it.groups.sortedBy { g -> g.id },
                trash = it.trash.sortedBy { x -> x.id },
                deleted = pruneTombstones(it.deleted, latest),
            )
        }
        return a.view() != b.view()
    }

    // Lixeira tem carimbo próprio: o lado com [Account.trashUpdatedAt] maior decide se a conta está nela; empate: na
    // lixeira (o mesmo em todo aparelho). Editar ou fixar não tira a conta da lixeira; só restaurar.
    private fun binned(a: Account, local: Account?, remote: Account?, inLocal: Boolean, inRemote: Boolean): Pair<Account, Boolean> {
        val bin = when {
            local == null -> inRemote
            remote == null -> inLocal
            remote.trashUpdatedAt > local.trashUpdatedAt -> inRemote
            local.trashUpdatedAt > remote.trashUpdatedAt -> inLocal
            else -> inLocal || inRemote
        }
        return a.copy(trashUpdatedAt = maxOf(local?.trashUpdatedAt ?: Long.MIN_VALUE, remote?.trashUpdatedAt ?: Long.MIN_VALUE)) to bin
    }

    // Fixar tem carimbo próprio: vence o [Account.pinnedUpdatedAt] maior, empate pelo texto ("true" > "false"), em todo aparelho igual.
    private fun pin(a: Account, local: Account?, remote: Account?): Account {
        if (local == null || remote == null) return a
        val p = if (wins(remote, local, { it.pinnedUpdatedAt }, compareBy<Account> { it.pinned })) remote else local
        return a.copy(pinned = p.pinned, pinnedUpdatedAt = p.pinnedUpdatedAt)
    }

    private fun gone(deleted: Map<String, Long>, id: String, updatedAt: Long) = (deleted[id] ?: Long.MIN_VALUE) >= updatedAt

    // [remote] vence [local] pelo carimbo; no empate, pela ordem canônica do conteúdo ([order]), igual em todo aparelho.
    private fun <T> wins(remote: T, local: T, at: (T) -> Long, order: Comparator<T>): Boolean =
        at(remote) > at(local) || (at(remote) == at(local) && order.compare(remote, local) > 0)

    private fun <T> newest(local: List<T>, remote: List<T>, id: (T) -> String, at: (T) -> Long, order: Comparator<T>): List<T> {
        val remoteById = remote.associateBy(id)
        val localIds = local.map(id).toSet()
        return local.map { l -> remoteById[id(l)]?.takeIf { wins(it, l, at, order) } ?: l } + remote.filter { id(it) !in localIds }
    }

    // A ordem canônica do desempate: campo a campo, na ordem em que estão aqui, pelo valor (número como número, ausente
    // antes de presente). Não depende do toString() de nenhuma classe, então um campo novo não muda quem já ganhava.
    // Fora daqui ficam o que se funde à parte, com carimbo próprio (fixar, lixeira), e o que é só deste aparelho.
    // Campo novo do item entra no fim da lista (ponytail: a ordem é de v0.5.0 em diante; mudá-la é mudança de formato).
    private val optional = nullsFirst<String>()
    private val idList = Comparator<List<String>> { a, b ->
        a.zip(b).firstNotNullOfOrNull { (x, y) -> x.compareTo(y).takeIf { it != 0 } } ?: a.size.compareTo(b.size)
    }
    private val accountOrder: Comparator<Account> = compareBy<Account> { it.issuer }
        .thenBy { it.label }
        .thenBy(optional) { it.nickname }
        .thenBy { it.secretBase32 }
        .thenBy { it.algorithm.name }
        .thenBy { it.digits }
        .thenBy { it.periodSeconds }
        .thenBy(optional) { it.groupId }
        .thenBy { it.createdAt }
        .thenBy(idList) { it.sites }
    private val groupOrder: Comparator<Group> = compareBy { it.name }
    private val settingsOrder: Comparator<Vault> = compareBy<Vault> { it.settings.normalized().clipboardClearSeconds }
        .thenBy { it.settings.normalized().lockAfterSeconds }
        .thenBy { it.settings.normalized().blockScreenshots }
        .thenBy { it.settings.normalized().groupSuggestionDismissed }
    private val vaultOrder: Comparator<Vault> = compareBy(idList) { v -> v.accounts.map { it.id } }

    private fun Vault.latestStamp() = maxOf(
        orderUpdatedAt,
        settingsUpdatedAt,
        (accounts + trash).maxOfOrNull { maxOf(it.updatedAt, it.pinnedUpdatedAt, it.trashUpdatedAt) } ?: 0L,
        groups.maxOfOrNull { it.updatedAt } ?: 0L,
        deleted.values.maxOrNull() ?: 0L,
    )
}
