package dev.sid.klefki.vault

import dev.sid.klefki.cloud.VaultMerge
import dev.sid.klefki.model.Account
import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.model.params
import dev.sid.klefki.model.shared
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.totp.Base32
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * [Unavailable]: the store failed to read, in a way that may pass (Keystore or IO); loading again may open it.
 * [Corrupt]: the bytes can never be read (decryption or decode failed).
 * [UnsupportedVersion]: saved by a newer app (schema `version` above [VaultCodec.CURRENT_VERSION]).
 * All three keep the vault locked and the file untouched.
 */
enum class LoadResult { Ok, Empty, Unavailable, Corrupt, UnsupportedVersion }

sealed interface AddResult {
    data class Added(val account: Account) : AddResult

    data class Duplicate(val existing: Account) : AddResult
}

data class ImportResult(val added: Int, val skippedDuplicates: Int)

/**
 * Encrypted vault state. [clock] returns the current time in epoch SECONDS.
 *
 * Mutations throw [IllegalStateException] when the vault is not writable (before [load] or after
 * [LoadResult.Unavailable] / [LoadResult.Corrupt] / [LoadResult.UnsupportedVersion]; another [load] or [restore] gets out
 * of the first two) and [IllegalArgumentException]
 * on invalid input.
 */
class VaultRepository(private val store: SecureStore, private val clock: () -> Long) {
    private val state = MutableStateFlow(Vault())
    private val mutex = Mutex()

    /** false before [load] and while the stored vault is unreadable; only [restore] makes it true again from there. */
    var writable = false
        private set

    val vault: StateFlow<Vault> = state.asStateFlow()

    /**
     * Why the stored vault is locked ([LoadResult.Unavailable], [LoadResult.Corrupt] or [LoadResult.UnsupportedVersion]);
     * null before [load] and once the vault is usable. [LoadResult.UnsupportedVersion] stays until a [load] succeeds,
     * so a later read failure never makes a newer app's vault replaceable.
     */
    var locked: LoadResult? = null
        private set

    suspend fun load(): LoadResult = mutex.withLock {
        val bytes = try {
            store.read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnreadableVault) {
            return lock(LoadResult.Corrupt)
        } catch (e: Exception) {
            return lock(LoadResult.Unavailable)
        }
        if (bytes == null) {
            open(Vault())
            return LoadResult.Empty
        }
        val decoded = VaultCodec.decode(bytes).getOrElse {
            return lock(if (it is VaultError.UnsupportedVersion) LoadResult.UnsupportedVersion else LoadResult.Corrupt)
        }
        open(decoded)
        purgeTrash(decoded)
        LoadResult.Ok
    }

    // Lixeira com mais de 90 dias: pelo relógio sem nuvem; com ela, pelo carimbo mais novo do cofre (como a fusão), que
    // protege um aparelho sem edição recente. Não há hora confiável: um aparelho que edita com o relógio adiantado põe
    // carimbos no futuro, e a lixeira pode ser esvaziada antes dos 90 dias em todos os aparelhos. Troca aceita.
    // Falha ao gravar fica para a próxima vez.
    private suspend fun purgeTrash(v: Vault) {
        val now = clock()
        val purged = VaultMerge.purgeTrash(v, if (v.cloud?.enabled == true) VaultMerge.contentTime(v, now) else now)
        if (purged == v) return
        try {
            commit(purged)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // O cofre segue aberto como estava.
        }
    }

    private fun open(v: Vault) {
        state.value = v
        writable = true
        locked = null
    }

    // The unreadable file stays untouched: every mutation is refused until an explicit recovery action exists.
    private fun lock(result: LoadResult): LoadResult {
        state.value = Vault()
        writable = false
        if (locked != LoadResult.UnsupportedVersion) locked = result
        return locked!!
    }

    private suspend fun <T> mutate(block: (Vault) -> Pair<Vault, T>): T = mutex.withLock {
        check(writable) { "Não foi possível alterar o cofre sem carregá-lo antes." }
        val (next, result) = block(state.value)
        if (next != state.value) commit(next)
        result
    }

    /**
     * Replaces the whole vault (accounts with their ids, groups, settings) and makes it writable again.
     * Works from Ok, Empty, Unavailable or Corrupt; call only after the user confirms, since it overwrites the stored
     * data. Over a vault not loaded or unreadable the stored bytes are first copied with [SecureStore.quarantine]; if
     * that fails, nothing is written. Throws [IllegalStateException] (nothing written) over [LoadResult.UnsupportedVersion]: that
     * file is readable by a newer app and must never be replaced. Throws [IllegalArgumentException] (nothing written)
     * for a vault newer than [VaultCodec.CURRENT_VERSION], which the next [load] would refuse; accounts whose secret or
     * parameters cannot generate a code are dropped.
     * With the cloud on, the accounts (and their pin and trash stamps), groups and order are re-stamped with the current time: an old file would
     * otherwise lose to the tombstones another phone already holds, and the restore would be undone by the next merge.
     * [link], when given, becomes the phone's sync link in the same write (the cloud restore uses it so a lock mid-restore never leaves the vault unlinked).
     * With the cloud off the file keeps its own stamps (accounts, groups, order, settings), so enabling the cloud later
     * never lets an old file beat a newer edit made on another phone.
     */
    suspend fun restore(v: Vault, link: CloudConfig? = null) = mutex.withLock {
        check(locked != LoadResult.UnsupportedVersion) { "Atualize o app antes de restaurar: as contas deste aparelho são de uma versão mais nova." }
        require(v.version <= VaultCodec.CURRENT_VERSION) { "Não foi possível restaurar um cofre de versão ${v.version}." }
        val accounts = v.accounts.filter { runCatching { it.params() }.isSuccess }
        val trash = v.trash.filter { runCatching { it.params() }.isSuccess }
        val now = clock()
        val stamp = state.value.cloud?.enabled == true
        val current = state.value
        val mine = (current.accounts + current.trash).associateBy { it.id }
        fun restamp(id: String, own: Long) = maxOf(VaultMerge.stampFor(current, id, now), VaultMerge.after(own, now))
        fun after(own: Long, theirs: Long?) = VaultMerge.after(maxOf(own, theirs ?: Long.MIN_VALUE), now)
        val clean = v.copy(
            accounts = if (stamp) {
                accounts.map {
                    it.copy(
                        updatedAt = restamp(it.id, it.updatedAt),
                        pinnedUpdatedAt = after(it.pinnedUpdatedAt, mine[it.id]?.pinnedUpdatedAt),
                        trashUpdatedAt = after(it.trashUpdatedAt, mine[it.id]?.trashUpdatedAt),
                    )
                }
            } else {
                accounts
            },
            // Na lixeira o carimbo dela fica: é dele que contam os 90 dias.
            trash = (if (stamp) trash.map { it.copy(updatedAt = restamp(it.id, it.updatedAt)) } else trash).sortedBy { it.id },
            groups = if (stamp) v.groups.map { it.copy(updatedAt = restamp(it.id, it.updatedAt)) } else v.groups,
            orderUpdatedAt = if (stamp) VaultMerge.after(maxOf(current.orderUpdatedAt, v.orderUpdatedAt), now) else v.orderUpdatedAt,
            settings = v.settings.normalized(),
            deleted = v.deleted - (accounts + trash).map { it.id }.toSet() - v.groups.map { it.id }.toSet(),
            // The phone keeps its own sync link: a backup file never brings one (nor takes it away). Only [link], which the
            // cloud restore passes, replaces it, in this same write.
            cloud = link ?: state.value.cloud,
        )
        if (!writable) {
            try {
                store.quarantine()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw QuarantineFailed(e)
            }
        }
        commit(clean)
        writable = true
        locked = null
    }

    /** The vault in the newest quarantine copy that still opens; null when there is none or it cannot be decoded. Changes nothing. */
    suspend fun quarantinedVault(): Vault? = try {
        store.readQuarantined()?.let { VaultCodec.decode(it).getOrNull() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Marks [id] deleted, stamped at least the newest stamp [v] holds for it (see [VaultMerge.deleteStamp]); old marks go by [now]. */
    private fun tombstone(v: Vault, id: String, now: Long) =
        VaultMerge.pruneTombstones(v.deleted, now) + (id to VaultMerge.deleteStamp(v, id, now))

    // A cancellation that lands after the bytes reach the disk must not leave memory on the old vault: write and publish as one step.
    private suspend fun commit(next: Vault) = withContext(NonCancellable) {
        store.write(VaultCodec.encode(next))
        state.value = next
    }

    /** Same rule as [add]: issuer, label and secret all match an existing account. */
    fun isDuplicate(p: ParsedAccount): Boolean = findDuplicate(p) != null

    /** The saved account that [add] would report as the duplicate of [p], if any. */
    fun findDuplicate(p: ParsedAccount): Account? = state.value.accounts.firstOrNull { it.matches(p) }

    /** With [allowDuplicate] the account is added even when [isDuplicate] is true. */
    suspend fun add(p: ParsedAccount, allowDuplicate: Boolean = false): AddResult = mutate { v ->
        val existing = v.accounts.firstOrNull { it.matches(p) }
        if (existing != null && !allowDuplicate) return@mutate v to AddResult.Duplicate(existing)
        val account = newAccount(p)
        v.copy(accounts = v.accounts + account) to AddResult.Added(account)
    }

    /**
     * [transform] runs under the repository lock on the account as it is now, so a change from another writer (a merge
     * from the cloud) is never written back over. The secret is validated only when it changes, so an account whose
     * stored secret is unusable can still be renamed. Throws [NoSuchElementException] when the account is gone.
     */
    suspend fun updateAccount(id: String, transform: (Account) -> Account) = mutate { v ->
        val current = v.accounts.firstOrNull { it.id == id } ?: throw NoSuchElementException("A conta não existe mais.")
        val next = transform(current).copy(id = id)
        if (next == current) return@mutate v to Unit
        if (next.secretBase32 != current.secretBase32) {
            require(runCatching { Base32.decode(next.secretBase32) }.getOrNull()?.isNotEmpty() == true) {
                "Não foi possível usar esse segredo."
            }
        }
        val stamped = next.copy(updatedAt = VaultMerge.stampFor(v, id, clock()))
        v.copy(accounts = v.accounts.map { if (it.id == id) stamped else it }) to Unit
    }

    /** Pins [id] on top of the codes list (or unpins it). Only the pin's own stamp moves, so a concurrent edit elsewhere still merges. */
    suspend fun setPinned(id: String, pinned: Boolean) = mutate { v ->
        val now = clock()
        v.copy(accounts = v.accounts.map { if (it.id == id && it.pinned != pinned) it.copy(pinned = pinned, pinnedUpdatedAt = VaultMerge.after(it.pinnedUpdatedAt, now)) else it }) to Unit
    }

    /** Moves [id] to [Vault.trash]: no code, no suggestion, out of every list. Only the trash stamp moves. */
    suspend fun trash(id: String) = mutate { v ->
        val a = v.accounts.firstOrNull { it.id == id } ?: return@mutate v to Unit
        val binned = a.copy(trashUpdatedAt = VaultMerge.after(a.trashUpdatedAt, clock()))
        v.copy(accounts = v.accounts.filterNot { it.id == id }, trash = (v.trash + binned).sortedBy { it.id }) to Unit
    }

    /**
     * Puts [id] back from the trash at [index] (clamped; null = at the end). Stamps the account, its trash stamp and the
     * order, so the restore wins over what other phones saw before it. A group deleted in the meantime is dropped.
     */
    suspend fun restoreFromTrash(id: String, index: Int? = null) = mutate { v ->
        val a = v.trash.firstOrNull { it.id == id } ?: return@mutate v to Unit
        val now = clock()
        val group = if (a.groupId != null && v.groups.none { it.id == a.groupId }) null else a.groupId
        val back = a.copy(groupId = group, updatedAt = VaultMerge.after(a.updatedAt, now), trashUpdatedAt = VaultMerge.after(a.trashUpdatedAt, now))
        v.copy(
            accounts = v.accounts.toMutableList().apply { add(index?.coerceIn(0, size) ?: size, back) },
            trash = v.trash.filterNot { it.id == id },
            orderUpdatedAt = VaultMerge.after(v.orderUpdatedAt, now),
        ) to Unit
    }

    /** Deletes everything in the trash for good: one tombstone per account, as [delete]. */
    suspend fun emptyTrash() = mutate { v ->
        val now = clock()
        v.copy(trash = emptyList(), deleted = v.trash.fold(v.deleted) { marks, a -> tombstone(v.copy(deleted = marks), a.id, now) }) to Unit
    }

    /** Deletes [id] for good, from the list or from the trash, leaving a tombstone. */
    suspend fun delete(id: String) = mutate { v ->
        if (v.accounts.none { it.id == id } && v.trash.none { it.id == id }) return@mutate v to Unit
        v.copy(
            accounts = v.accounts.filterNot { it.id == id },
            trash = v.trash.filterNot { it.id == id },
            deleted = tombstone(v, id, clock()),
        ) to Unit
    }

    suspend fun move(id: String, toIndex: Int) = mutate { v ->
        val item = v.accounts.firstOrNull { it.id == id } ?: return@mutate v to Unit
        val rest = v.accounts - item
        val moved = rest.toMutableList().apply { add(toIndex.coerceIn(0, rest.size), item) }
        if (moved == v.accounts) v to Unit else v.copy(accounts = moved, orderUpdatedAt = VaultMerge.after(v.orderUpdatedAt, clock())) to Unit
    }

    /** Puts [id] right before (or, with [after], right after) [anchorId], whatever the order is now; [NoSuchElementException] when either is gone. */
    suspend fun moveNextTo(id: String, anchorId: String, after: Boolean) = mutate { v ->
        val item = v.accounts.firstOrNull { it.id == id } ?: throw NoSuchElementException("A conta não existe mais.")
        val rest = v.accounts - item
        val anchor = rest.indexOfFirst { it.id == anchorId }
        if (anchor < 0) throw NoSuchElementException("A conta vizinha não existe mais.")
        val moved = rest.toMutableList().apply { add(if (after) anchor + 1 else anchor, item) }
        if (moved == v.accounts) v to Unit else v.copy(accounts = moved, orderUpdatedAt = VaultMerge.after(v.orderUpdatedAt, clock())) to Unit
    }

    /** [accountIds] is the group's full membership; accounts no longer listed are ungrouped. */
    suspend fun upsertGroup(g: Group, accountIds: List<String>) = mutate { v -> upsert(v, g, accountIds) to Unit }

    /**
     * Edits group [id] under the repository lock: [change] gets the group and [members] the ids of its accounts as they
     * are now, so a membership or a name another writer just merged in is never written back over. Accounts that leave
     * the group are ungrouped. Throws [NoSuchElementException] when the group is gone.
     */
    suspend fun updateGroup(id: String, members: (List<String>) -> List<String> = { it }, change: (Group) -> Group = { it }) = mutate { v ->
        val group = v.groups.firstOrNull { it.id == id } ?: throw NoSuchElementException("O grupo não existe mais.")
        upsert(v, change(group).copy(id = id), members(v.accounts.filter { it.groupId == id }.map { it.id }).distinct()) to Unit
    }

    suspend fun updateGroupMembers(id: String, members: (List<String>) -> List<String>) = updateGroup(id, members)

    private fun upsert(v: Vault, g: Group, accountIds: List<String>): Vault {
        val now = clock()
        val current = v.groups.firstOrNull { it.id == g.id }
        val stamped = if (current != null && current.copy(updatedAt = 0) == g.copy(updatedAt = 0)) current else g.copy(updatedAt = VaultMerge.stampFor(v, g.id, now))
        val groups = if (current != null) v.groups.map { if (it.id == g.id) stamped else it } else v.groups + stamped
        val accounts = v.accounts.map {
            when {
                it.id in accountIds && it.groupId != g.id -> it.copy(groupId = g.id, updatedAt = VaultMerge.after(it.updatedAt, now))
                it.id !in accountIds && it.groupId == g.id -> it.copy(groupId = null, updatedAt = VaultMerge.after(it.updatedAt, now))
                else -> it
            }
        }
        return v.copy(groups = groups, accounts = accounts, deleted = v.deleted - g.id)
    }

    suspend fun deleteGroup(id: String) = mutate { v ->
        val now = clock()
        v.copy(
            groups = v.groups.filterNot { it.id == id },
            accounts = v.accounts.map { if (it.groupId == id) it.copy(groupId = null, updatedAt = VaultMerge.after(it.updatedAt, now)) else it },
            deleted = if (v.groups.any { it.id == id }) tombstone(v, id, now) else v.deleted,
        ) to Unit
    }

    /** Open or closed is this phone's own view: no stamp, so it is never sent and another phone's merge keeps its own. */
    suspend fun setGroupExpanded(id: String, expanded: Boolean) = mutate { v ->
        v.copy(groups = v.groups.map { if (it.id == id && it.expanded != expanded) it.copy(expanded = expanded) else it }) to Unit
    }

    /** Flips open/closed on the current value, under the lock; same rules as [setGroupExpanded]. */
    suspend fun toggleGroupExpanded(id: String) = mutate { v ->
        v.copy(groups = v.groups.map { if (it.id == id) it.copy(expanded = !it.expanded) else it }) to Unit
    }

    /**
     * [transform] runs under the repository lock on the latest settings, so concurrent changes never drop each other's fields.
     * A change only to this phone's own fields (see [VaultSettings.shared]) keeps the stamp: nothing to sync.
     */
    suspend fun updateSettings(transform: (VaultSettings) -> VaultSettings) =
        mutate { v ->
            val next = transform(v.settings)
            when {
                next == v.settings -> v to Unit
                next.shared() == v.settings.shared() -> v.copy(settings = next) to Unit
                else -> v.copy(settings = next, settingsUpdatedAt = VaultMerge.after(v.settingsUpdatedAt, clock())) to Unit
            }
        }

    /** Pareia (ou re-pareia, pelo canal) um computador. */
    suspend fun addComputer(c: Computer) = mutate { v ->
        v.copy(computers = v.computers.filterNot { it.channel == c.channel } + c) to Unit
    }

    /** Tira o computador e as escolhas de site que ele confirmou (chaves `"<canal> <origem>"`). */
    suspend fun removeComputer(channel: String) = mutate { v ->
        v.copy(
            computers = v.computers.filterNot { it.channel == channel },
            siteChoices = v.siteChoices.filterKeys { !it.startsWith("$channel ") },
        ) to Unit
    }

    /** [lastRequestAt]: `ts` (milissegundos) do último pedido recebido do computador. */
    suspend fun touchComputer(channel: String, lastRequestAt: Long) = mutate { v ->
        v.copy(computers = v.computers.map { if (it.channel == channel) it.copy(lastRequestAt = lastRequestAt) else it }) to Unit
    }

    suspend fun setSiteChoice(origin: String, accountId: String) = mutate { v ->
        v.copy(siteChoices = v.siteChoices + (origin to accountId)) to Unit
    }

    /** Liga [origin] à conta [accountId] (sem repetir); conta que não existe mais é ignorada. */
    suspend fun addSite(accountId: String, origin: String) = mutate { v ->
        val now = clock()
        v.copy(accounts = v.accounts.map { if (it.id == accountId && origin !in it.sites) it.copy(sites = it.sites + origin, updatedAt = VaultMerge.after(it.updatedAt, now)) else it }) to Unit
    }

    suspend fun removeSite(accountId: String, origin: String) = mutate { v ->
        val now = clock()
        v.copy(accounts = v.accounts.map { if (it.id == accountId && origin in it.sites) it.copy(sites = it.sites - origin, updatedAt = VaultMerge.after(it.updatedAt, now)) else it }) to Unit
    }

    /** For the sync engine: writes [transform]'s result as is, with no new stamps, under the repository lock. */
    suspend fun applyMerged(transform: (Vault) -> Vault) = mutate { v -> transform(v) to Unit }

    /** Changes only the cloud settings of this device; no stamp moves, so it never counts as an edit to sync. */
    suspend fun setCloud(transform: (CloudConfig?) -> CloudConfig?) = mutate { v -> v.copy(cloud = transform(v.cloud)) to Unit }

    suspend fun importAccounts(list: List<ParsedAccount>): ImportResult = mutate { v ->
        var accounts = v.accounts
        var skipped = 0
        for (p in list) {
            if (accounts.any { it.matches(p) }) skipped++ else accounts = accounts + newAccount(p)
        }
        v.copy(accounts = accounts) to ImportResult(accounts.size - v.accounts.size, skipped)
    }

    private fun Account.matches(p: ParsedAccount) =
        issuer == p.issuer && label == p.label &&
            runCatching { Base32.decode(secretBase32) }.getOrNull()?.contentEquals(p.params.secret) == true

    @OptIn(ExperimentalUuidApi::class)
    private fun newAccount(p: ParsedAccount, now: Long = clock()) = Account(
        id = Uuid.random().toString(),
        issuer = p.issuer,
        label = p.label,
        nickname = p.nickname,
        secretBase32 = Base32.encode(p.params.secret),
        algorithm = p.params.algorithm,
        digits = p.params.digits,
        periodSeconds = p.params.periodSeconds,
        createdAt = now,
        updatedAt = now,
    )
}
