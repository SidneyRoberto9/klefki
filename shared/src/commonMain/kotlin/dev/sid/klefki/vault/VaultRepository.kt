package dev.sid.klefki.vault

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.model.params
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

enum class LoadResult { Ok, Empty, Corrupt }

sealed interface AddResult {
    data class Added(val account: Account) : AddResult

    data class Duplicate(val existing: Account) : AddResult
}

data class ImportResult(val added: Int, val skippedDuplicates: Int)

/**
 * Encrypted vault state. [clock] returns the current time in epoch SECONDS.
 *
 * Mutations throw [IllegalStateException] when the vault is not writable (before [load] or after
 * [LoadResult.Corrupt]; [restore] is the only way out of Corrupt) and [IllegalArgumentException]
 * on invalid input.
 */
class VaultRepository(private val store: SecureStore, private val clock: () -> Long) {
    private val state = MutableStateFlow(Vault())
    private val mutex = Mutex()

    /** false before [load] and while the stored vault is unreadable; only [restore] makes it true again from there. */
    var writable = false
        private set

    val vault: StateFlow<Vault> = state.asStateFlow()

    suspend fun load(): LoadResult = mutex.withLock {
        val bytes = try {
            store.read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return lock()
        }
        if (bytes == null) {
            state.value = Vault()
            writable = true
            return LoadResult.Empty
        }
        val decoded = VaultCodec.decode(bytes).getOrNull() ?: return lock()
        state.value = decoded
        writable = true
        LoadResult.Ok
    }

    // The unreadable file stays untouched: every mutation is refused until an explicit recovery action exists.
    private fun lock(): LoadResult {
        state.value = Vault()
        writable = false
        return LoadResult.Corrupt
    }

    private suspend fun <T> mutate(block: (Vault) -> Pair<Vault, T>): T = mutex.withLock {
        check(writable) { "Não foi possível alterar o cofre sem carregá-lo antes." }
        val (next, result) = block(state.value)
        if (next != state.value) commit(next)
        result
    }

    /**
     * Replaces the whole vault (accounts with their ids, groups, settings) and makes it writable again.
     * Works from Ok, Empty or Corrupt; call only after the user confirms, since it overwrites the stored data.
     * Throws [IllegalArgumentException] (nothing written) for a vault newer than [VaultCodec.CURRENT_VERSION], which
     * the next [load] would refuse; accounts whose secret or parameters cannot generate a code are dropped.
     */
    suspend fun restore(v: Vault) = mutex.withLock {
        require(v.version <= VaultCodec.CURRENT_VERSION) { "Não foi possível restaurar um cofre de versão ${v.version}." }
        val clean = v.copy(accounts = v.accounts.filter { runCatching { it.params() }.isSuccess })
        commit(clean)
        writable = true
    }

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

    /** The secret is validated only when it changes, so an account whose stored secret is unusable can still be renamed. */
    suspend fun update(a: Account) = mutate { v ->
        val current = v.accounts.firstOrNull { it.id == a.id }
        if (current == null || a.secretBase32 != current.secretBase32) {
            require(runCatching { Base32.decode(a.secretBase32) }.getOrNull()?.isNotEmpty() == true) {
                "Não foi possível usar esse segredo."
            }
        }
        v.copy(accounts = v.accounts.map { if (it.id == a.id) a else it }) to Unit
    }

    suspend fun delete(id: String) = mutate { v ->
        v.copy(accounts = v.accounts.filterNot { it.id == id }) to Unit
    }

    /**
     * Puts back an account deleted a moment ago, at [index] (clamped); does nothing if its id is already there.
     * A group that was deleted in the meantime is dropped from the account.
     */
    suspend fun undelete(a: Account, index: Int) = mutate { v ->
        if (v.accounts.any { it.id == a.id }) return@mutate v to Unit
        val back = if (a.groupId != null && v.groups.none { it.id == a.groupId }) a.copy(groupId = null) else a
        v.copy(accounts = v.accounts.toMutableList().apply { add(index.coerceIn(0, size), back) }) to Unit
    }

    suspend fun move(id: String, toIndex: Int) = mutate { v ->
        val item = v.accounts.firstOrNull { it.id == id } ?: return@mutate v to Unit
        val rest = v.accounts - item
        v.copy(accounts = rest.toMutableList().apply { add(toIndex.coerceIn(0, rest.size), item) }) to Unit
    }

    /** [accountIds] is the group's full membership; accounts no longer listed are ungrouped. */
    suspend fun upsertGroup(g: Group, accountIds: List<String>) = mutate { v ->
        val groups = if (v.groups.any { it.id == g.id }) v.groups.map { if (it.id == g.id) g else it } else v.groups + g
        val accounts = v.accounts.map {
            when {
                it.id in accountIds -> it.copy(groupId = g.id)
                it.groupId == g.id -> it.copy(groupId = null)
                else -> it
            }
        }
        v.copy(groups = groups, accounts = accounts) to Unit
    }

    suspend fun deleteGroup(id: String) = mutate { v ->
        v.copy(
            groups = v.groups.filterNot { it.id == id },
            accounts = v.accounts.map { if (it.groupId == id) it.copy(groupId = null) else it },
        ) to Unit
    }

    suspend fun setGroupExpanded(id: String, expanded: Boolean) = mutate { v ->
        v.copy(groups = v.groups.map { if (it.id == id) it.copy(expanded = expanded) else it }) to Unit
    }

    /** [transform] runs under the repository lock on the latest settings, so concurrent changes never drop each other's fields. */
    suspend fun updateSettings(transform: (VaultSettings) -> VaultSettings) =
        mutate { v -> v.copy(settings = transform(v.settings)) to Unit }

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
        v.copy(accounts = v.accounts.map { if (it.id == accountId && origin !in it.sites) it.copy(sites = it.sites + origin) else it }) to Unit
    }

    suspend fun removeSite(accountId: String, origin: String) = mutate { v ->
        v.copy(accounts = v.accounts.map { if (it.id == accountId) it.copy(sites = it.sites - origin) else it }) to Unit
    }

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
    private fun newAccount(p: ParsedAccount) = Account(
        id = Uuid.random().toString(),
        issuer = p.issuer,
        label = p.label,
        nickname = p.nickname,
        secretBase32 = Base32.encode(p.params.secret),
        algorithm = p.params.algorithm,
        digits = p.params.digits,
        periodSeconds = p.params.periodSeconds,
        createdAt = clock(),
    )
}
