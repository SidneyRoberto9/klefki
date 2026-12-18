package dev.sid.klefki.cloud

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.LOCK_AFTER_OPTIONS
import dev.sid.klefki.model.CLIPBOARD_CLEAR_OPTIONS
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.model.shared
import dev.sid.klefki.model.syncable
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.vault.VaultCodec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A fusão exatamente como a v0.3.1 a publicou (`git show v0.3.1:shared/.../VaultMerge.kt`). Não mude: é o aparelho antigo
 * que continua na mesma nuvem. Ele carimba com o relógio de parede e lê o JSON com o mesmo esquema 1.
 */
private object V031Merge {
    private const val TOMBSTONE_SECONDS = 90L * 24 * 3600

    fun merge(local: Vault, remote: Vault): Vault {
        val deleted = (local.deleted.keys + remote.deleted.keys).associateWith {
            maxOf(local.deleted[it] ?: 0L, remote.deleted[it] ?: 0L)
        }
        val groups = newest(local.groups, remote.groups, { it.id }, { it.updatedAt }).filter { !gone(deleted, it.id, it.updatedAt) }
        val groupIds = groups.map { it.id }.toSet()
        val accounts = newest(local.accounts, remote.accounts, { it.id }, { it.updatedAt })
            .filter { !gone(deleted, it.id, it.updatedAt) }
            .map { if (it.groupId != null && it.groupId !in groupIds) it.copy(groupId = null) else it }
        val byId = accounts.associateBy { it.id }
        val (first, second) = if (remote.orderUpdatedAt > local.orderUpdatedAt) remote to local else local to remote
        val order = (first.accounts.map { it.id } + second.accounts.map { it.id }).distinct()
        val newerSettings = if (remote.settingsUpdatedAt > local.settingsUpdatedAt) remote else local
        val now = maxOf(local.latestStamp(), remote.latestStamp())
        return local.copy(
            version = maxOf(local.version, remote.version),
            accounts = order.mapNotNull { byId[it] },
            groups = groups,
            settings = newerSettings.settings,
            deleted = deleted.filterValues { now - it <= TOMBSTONE_SECONDS },
            orderUpdatedAt = maxOf(local.orderUpdatedAt, remote.orderUpdatedAt),
            settingsUpdatedAt = maxOf(local.settingsUpdatedAt, remote.settingsUpdatedAt),
        )
    }

    private fun gone(deleted: Map<String, Long>, id: String, updatedAt: Long) = (deleted[id] ?: Long.MIN_VALUE) >= updatedAt

    private fun <T> newest(local: List<T>, remote: List<T>, id: (T) -> String, at: (T) -> Long): List<T> {
        val remoteById = remote.associateBy(id)
        val localIds = local.map(id).toSet()
        return local.map { l -> remoteById[id(l)]?.takeIf { at(it) > at(l) } ?: l } + remote.filter { id(it) !in localIds }
    }

    private fun Vault.latestStamp() = maxOf(
        orderUpdatedAt,
        settingsUpdatedAt,
        accounts.maxOfOrNull { it.updatedAt } ?: 0L,
        groups.maxOfOrNull { it.updatedAt } ?: 0L,
        deleted.values.maxOrNull() ?: 0L,
    )
}

/** Um aparelho v0.3.1 e um desta versão na mesma nuvem, e as propriedades da fusão. Tempos em segundos. */
class VaultMergeCompatibilityTest {
    // O conteúdo da nuvem como a v0.3.1 grava (esquema 1, as mesmas chaves do golden de VaultCodecTest).
    private val v031Cloud = """{"version":1,""" +
        """"accounts":[{"id":"a1","issuer":"GitHub","label":"sid","nickname":null,"secretBase32":"JBSWY3DPEHPK3PXP","algorithm":"SHA1","digits":6,"periodSeconds":30,"groupId":"g1","createdAt":1000,"sites":[],"updatedAt":2000},""" +
        """{"id":"a2","issuer":"Banco","label":"sid","nickname":null,"secretBase32":"GEZDGNBVGY3TQOJQ","algorithm":"SHA1","digits":6,"periodSeconds":30,"groupId":null,"createdAt":1000,"sites":[],"updatedAt":2000}],""" +
        """"groups":[{"id":"g1","name":"Trabalho","expanded":true,"updatedAt":2000}],""" +
        """"settings":{"clipboardClearSeconds":30,"blockScreenshots":true,"groupSuggestionDismissed":false,"lockAfterSeconds":30,"lastBackupAt":1500,"lastBackupAccounts":2,"cloudAskDismissed":false},""" +
        """"computers":[],"siteChoices":{},"deleted":{},"orderUpdatedAt":2000,"settingsUpdatedAt":2000,"cloud":null}"""

    private fun decode(json: String) = VaultCodec.decode(json.encodeToByteArray()).getOrThrow()

    // O que vai para a nuvem e volta: o mesmo JSON que a v0.3.1 decodifica.
    private fun Vault.viaCloud() = decode(VaultCodec.encode(syncable()).decodeToString())

    private fun Vault.ids() = accounts.map { it.id }.sorted()

    @Test
    fun theOldPhoneDoesNotBringBackAnAccountDeletedOnTheNewPhone() {
        val old = decode(v031Cloud)
        val new = decode(v031Cloud).let { v ->
            v.copy(accounts = v.accounts.filterNot { it.id == "a2" }, deleted = mapOf("a2" to VaultMerge.stampFor(v, "a2", 5_000)))
        }

        val oldAfter = V031Merge.merge(old, new.viaCloud())
        val newAfter = VaultMerge.merge(new, oldAfter.viaCloud(), now = 6_000)

        assertEquals(listOf("a1"), oldAfter.ids())
        assertEquals(listOf("a1"), newAfter.ids())
        assertEquals(newAfter.shared(), V031Merge.merge(oldAfter, newAfter.viaCloud()).shared())
    }

    @Test
    fun anAccountRestoredOnTheNewPhoneStaysOnTheOldPhone() {
        val deletedEverywhere = decode(v031Cloud).let { it.copy(accounts = it.accounts.filterNot { a -> a.id == "a2" }, deleted = mapOf("a2" to 5_000L)) }
        val new = VaultMerge.restoreVersion(deletedEverywhere, decode(v031Cloud), now = 7_000)

        val oldAfter = V031Merge.merge(deletedEverywhere, new.viaCloud())

        assertEquals(listOf("a1", "a2"), oldAfter.ids())
        assertEquals(listOf("a1", "a2"), VaultMerge.merge(new, oldAfter.viaCloud(), now = 8_000).ids())
    }

    @Test
    fun theOldPhonesEditsReachTheNewPhoneWhichKeepsItsOwnLastBackupAndGroupView() {
        val new = decode(v031Cloud).let {
            it.copy(
                settings = it.settings.copy(lastBackupAt = 4_000, lastBackupAccounts = 2),
                groups = it.groups.map { g -> g.copy(expanded = false) },
            )
        }
        // A v0.3.1 carimba tudo com o relógio, inclusive recolher o grupo e anotar o backup.
        val old = decode(v031Cloud).let { v ->
            v.copy(
                accounts = v.accounts.map { if (it.id == "a1") it.copy(nickname = "trabalho", updatedAt = 5_000) else it },
                groups = v.groups.map { it.copy(name = "Empresa", expanded = true, updatedAt = 5_000) },
                settings = v.settings.copy(clipboardClearSeconds = 60, lastBackupAt = 4_500),
                settingsUpdatedAt = 5_000,
            )
        }

        val merged = VaultMerge.merge(new, old.viaCloud(), now = 6_000)

        assertEquals("trabalho", merged.accounts.first { it.id == "a1" }.nickname)
        assertEquals(Group("g1", "Empresa", expanded = false, updatedAt = 5_000), merged.groups.single())
        assertEquals(60, merged.settings.clipboardClearSeconds)
        assertEquals(4_000L, merged.settings.lastBackupAt)
        // E a v0.3.1, ao ler o que o aparelho novo envia, não perde nada do que fez.
        val back = V031Merge.merge(old, merged.viaCloud())
        assertEquals(old.shared(), back.shared())
    }

    // ---- Propriedades, sobre cofres aleatórios (semente fixa) com ids em comum para haver conflito.

    private val day = 24L * 3600
    private val now = 100 * day
    private val pool = List(8) { "id$it" }
    private val groupPool = List(3) { "g$it" }

    // O conteúdo depende só de (id, carimbo): dois lados com o mesmo carimbo têm o mesmo conteúdo, como na vida real.
    private fun account(id: String, at: Long) = Account(
        id, "Issuer $id", "label $at", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30,
        groupPool.getOrNull((at % (groupPool.size + 1)).toInt()), 1L, emptyList(), at,
    )

    private fun Random.stamp() = nextLong(now - 60 * day, now)

    private fun Random.vault(): Vault {
        val ids = pool.shuffled(this)
        val live = ids.take(nextInt(0, 6))
        val dead = ids.drop(live.size).take(nextInt(0, 3))
        val groups = groupPool.filter { nextBoolean() }.map { Group(it, "G $it", expanded = nextBoolean(), updatedAt = stamp()) }
        val groupIds = groups.map { it.id }.toSet()
        val settingsAt = stamp()
        return Vault(
            accounts = live.map { account(it, stamp()) }.map { if (it.groupId in groupIds) it else it.copy(groupId = null) },
            groups = groups,
            settings = VaultSettings(
                clipboardClearSeconds = CLIPBOARD_CLEAR_OPTIONS[(settingsAt % CLIPBOARD_CLEAR_OPTIONS.size).toInt()],
                lockAfterSeconds = LOCK_AFTER_OPTIONS[(settingsAt % LOCK_AFTER_OPTIONS.size).toInt()],
                lastBackupAt = stamp(),
            ),
            deleted = dead.associateWith { stamp() },
            orderUpdatedAt = stamp(),
            settingsUpdatedAt = settingsAt,
        )
    }

    // A fusão pode diferir só no que é de cada aparelho e, com empate de carimbo da ordem, na ordem (fica a do local).
    private fun Vault.content(): Vault = shared().let { it.copy(accounts = it.accounts.sortedBy { a -> a.id }, groups = it.groups.sortedBy { g -> g.id }) }

    private fun cases(block: (Vault, Vault) -> Unit) {
        val random = Random(20261218)
        repeat(500) { block(random.vault(), random.vault()) }
    }

    @Test
    fun mergingAVaultWithItselfChangesNothing() = cases { a, _ ->
        assertEquals(a, VaultMerge.merge(a, a, now))
    }

    @Test
    fun mergingTheSameRemoteAgainChangesNothing() = cases { a, b ->
        val once = VaultMerge.merge(a, b, now)
        assertEquals(once, VaultMerge.merge(once, b, now))
    }

    @Test
    fun theMergeIsCommutativeOnContent() = cases { a, b ->
        val ab = VaultMerge.merge(a, b, now)
        val ba = VaultMerge.merge(b, a, now)
        assertEquals(ab.content(), ba.content())
        if (a.orderUpdatedAt != b.orderUpdatedAt) assertEquals(ab.accounts.map { it.id }, ba.accounts.map { it.id })
    }

    @Test
    fun anOldAndANewPhoneMergeToTheSameContent() = cases { a, b ->
        assertEquals(V031Merge.merge(a, b).content(), VaultMerge.merge(a, b, now).content())
        assertEquals(V031Merge.merge(a, b).accounts.map { it.id }, VaultMerge.merge(a, b, now).accounts.map { it.id })
    }
}
