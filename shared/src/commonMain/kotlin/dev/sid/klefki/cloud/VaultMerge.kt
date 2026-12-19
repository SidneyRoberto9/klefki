package dev.sid.klefki.cloud

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.shared

object VaultMerge {
    private const val TOMBSTONE_SECONDS = 90L * 24 * 3600

    /** Quanto um carimbo pode estar à frente do relógio deste aparelho antes de ser tratado como fora de hora. */
    private const val MAX_AHEAD_SECONDS = 5L * 60

    /** Tira as marcas de apagado com mais de 90 dias em relação a [now] (segundos). */
    fun pruneTombstones(deleted: Map<String, Long>, now: Long): Map<String, Long> =
        deleted.filterValues { now - it <= TOMBSTONE_SECONDS }

    /**
     * Junta dois cofres sem perder conta: a união por id, o `updatedAt` maior vence (empate com conteúdo diferente: o de
     * texto maior, o mesmo em todo aparelho, para todos convergirem; vale também para a ordem e os ajustes), e uma conta ou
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
        val groups = newest(local.groups, remote.groups, { it.id }, { it.updatedAt }, { it.copy(expanded = true).toString() })
            .filter { !gone(deleted, it.id, it.updatedAt) }
            .map { g -> expanded[g.id]?.let { g.copy(expanded = it) } ?: g }
        val groupIds = groups.map { it.id }.toSet()
        val localById = local.accounts.associateBy { it.id }
        val remoteById = remote.accounts.associateBy { it.id }
        val accounts = newest(local.accounts, remote.accounts, { it.id }, { it.updatedAt }, { it.toString() })
            .filter { !gone(deleted, it.id, it.updatedAt) }
            .map { a -> pin(a, localById[a.id], remoteById[a.id]) }
            .map { if (it.groupId != null && it.groupId !in groupIds) it.copy(groupId = null) else it }
        val byId = accounts.associateBy { it.id }
        val orderKey = { v: Vault -> v.accounts.map { it.id }.toString() }
        val (first, second) = if (wins(remote, local, { it.orderUpdatedAt }, orderKey)) remote to local else local to remote
        val order = (first.accounts.map { it.id } + second.accounts.map { it.id }).distinct()
        val newerSettings = if (wins(remote, local, { it.settingsUpdatedAt }, { it.settings.normalized().shared().toString() })) remote else local
        val latest = minOf(maxOf(local.latestStamp(), remote.latestStamp()), now + MAX_AHEAD_SECONDS)
        return local.copy(
            version = maxOf(local.version, remote.version),
            accounts = order.mapNotNull { byId[it] },
            groups = groups,
            settings = newerSettings.settings.normalized().copy(
                lastBackupAt = local.settings.lastBackupAt,
                lastBackupAccounts = local.settings.lastBackupAccounts,
                cloudAskDismissed = local.settings.cloudAskDismissed,
            ),
            deleted = pruneTombstones(deleted, latest),
            orderUpdatedAt = maxOf(local.orderUpdatedAt, remote.orderUpdatedAt),
            settingsUpdatedAt = maxOf(local.settingsUpdatedAt, remote.settingsUpdatedAt),
        )
    }

    /**
     * Volta a [old] sem apagar o que nasceu depois: cada conta e grupo de [old] entra carimbado [after] o que [current]
     * tem para o mesmo id (edição ou marca de `deleted`, mesmo de um relógio adiantado), no lugar do atual de mesmo id e
     * sem a marca; o que só existe em [current] fica.
     */
    fun restoreVersion(current: Vault, old: Vault, now: Long): Vault {
        val groups = old.groups.map { it.copy(updatedAt = stampFor(current, it.id, now)) }
        val groupsById = groups.associateBy { it.id }
        val groupIds = groupsById.keys + current.groups.map { it.id }
        val pins = current.accounts.associate { it.id to it.pinnedUpdatedAt }
        val restored = old.accounts.map {
            it.copy(
                updatedAt = stampFor(current, it.id, now),
                pinnedUpdatedAt = after(maxOf(it.pinnedUpdatedAt, pins[it.id] ?: Long.MIN_VALUE), now),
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
        v.groups.firstOrNull { it.id == id }?.updatedAt ?: Long.MIN_VALUE,
        v.deleted[id] ?: Long.MIN_VALUE,
    )

    /**
     * [a] e [b] diferem no que outro aparelho aproveita ([shared])? Decide se há o que enviar. As marcas de apagado dos dois
     * são podadas pela regra da v0.3.1 (90 dias antes do carimbo mais novo dos dois, sem limite pelo relógio): a decisão
     * não depende do relógio deste aparelho, então dois aparelhos com relógios diferentes (ou um v0.3.1) não ficam
     * reenviando uma marca que um guarda e o outro já podou.
     */
    fun differs(a: Vault, b: Vault): Boolean {
        val latest = maxOf(a.latestStamp(), b.latestStamp())
        // A lista de grupos não tem carimbo de ordem, e a ordem das contas com o mesmo carimbo é um empate que a v0.3.1
        // resolve para o próprio lado: nos dois casos cada aparelho fica com a sua ordem, e ela não conta como mudança.
        val orderTie = a.orderUpdatedAt == b.orderUpdatedAt
        fun Vault.view() = shared().let {
            it.copy(
                accounts = if (orderTie) it.accounts.sortedBy { x -> x.id } else it.accounts,
                groups = it.groups.sortedBy { g -> g.id },
                deleted = pruneTombstones(it.deleted, latest),
            )
        }
        return a.view() != b.view()
    }

    // Fixar tem carimbo próprio: vence o [Account.pinnedUpdatedAt] maior, empate pelo texto ("true" > "false"), em todo aparelho igual.
    private fun pin(a: Account, local: Account?, remote: Account?): Account {
        if (local == null || remote == null) return a
        val p = if (wins(remote, local, { it.pinnedUpdatedAt }, { it.pinned.toString() })) remote else local
        return a.copy(pinned = p.pinned, pinnedUpdatedAt = p.pinnedUpdatedAt)
    }

    private fun gone(deleted: Map<String, Long>, id: String, updatedAt: Long) = (deleted[id] ?: Long.MIN_VALUE) >= updatedAt

    // [remote] vence [local] pelo carimbo; no empate, pelo texto do conteúdo ([key]), igual em todo aparelho.
    private fun <T> wins(remote: T, local: T, at: (T) -> Long, key: (T) -> String): Boolean =
        at(remote) > at(local) || (at(remote) == at(local) && key(remote) > key(local))

    private fun <T> newest(local: List<T>, remote: List<T>, id: (T) -> String, at: (T) -> Long, key: (T) -> String): List<T> {
        val remoteById = remote.associateBy(id)
        val localIds = local.map(id).toSet()
        return local.map { l -> remoteById[id(l)]?.takeIf { wins(it, l, at, key) } ?: l } + remote.filter { id(it) !in localIds }
    }

    private fun Vault.latestStamp() = maxOf(
        orderUpdatedAt,
        settingsUpdatedAt,
        accounts.maxOfOrNull { it.updatedAt } ?: 0L,
        groups.maxOfOrNull { it.updatedAt } ?: 0L,
        deleted.values.maxOrNull() ?: 0L,
    )
}
