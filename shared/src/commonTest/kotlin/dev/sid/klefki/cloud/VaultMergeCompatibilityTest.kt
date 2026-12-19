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

    // [trash]: só os aparelhos novos (esquema 2) têm lixeira.
    private fun Random.vault(trash: Boolean = true): Vault {
        val ids = pool.shuffled(this)
        val live = ids.take(nextInt(0, 6))
        val dead = ids.drop(live.size).take(nextInt(0, 3))
        val binned = if (trash) ids.drop(live.size + dead.size).take(nextInt(0, 3)) else emptyList()
        val groups = groupPool.filter { nextBoolean() }.map { Group(it, "G $it", expanded = nextBoolean(), updatedAt = stamp()) }
        val groupIds = groups.map { it.id }.toSet()
        val settingsAt = stamp()
        return Vault(
            accounts = live.map { account(it, stamp()) }.map { if (it.groupId in groupIds) it else it.copy(groupId = null) },
            trash = binned.map { account(it, stamp()).copy(trashUpdatedAt = stamp()) }
                .map { if (it.groupId in groupIds) it else it.copy(groupId = null) }.sortedBy { it.id },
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
        val (x, y) = a.copy(trash = emptyList()) to b.copy(trash = emptyList())
        assertEquals(V031Merge.merge(x, y).content(), VaultMerge.merge(x, y, now).content())
        assertEquals(V031Merge.merge(x, y).accounts.map { it.id }, VaultMerge.merge(x, y, now).accounts.map { it.id })
    }

    // ---- Ponto fixo: dois aparelhos (relógios quaisquer, um deles talvez v0.3.1) sincronizando pela mesma nuvem param de
    // enviar depois de duas voltas cada. Cada envio gasta uma das versões que o relay guarda.

    private class Phone(var vault: Vault, val now: Long, val old: Boolean) {
        var seen = 0
        var synced: Vault? = null
    }

    private class Cloud(var vault: Vault, var version: Int)

    /** Uma volta como o [CloudSync] (ou o da v0.3.1): funde se a nuvem mudou, envia se o resultado difere. true = enviou. */
    private fun Phone.sync(cloud: Cloud): Boolean {
        if (cloud.version > seen) {
            vault = if (old) V031Merge.merge(vault, cloud.vault) else VaultMerge.merge(vault, cloud.vault, now)
            synced = cloud.vault
            seen = cloud.version
        }
        val base = synced
        val changed = when {
            base == null -> true
            old -> vault.syncable() != base.syncable()
            else -> VaultMerge.differs(vault, base)
        }
        if (!changed) return false
        cloud.vault = vault.syncable()
        cloud.version++
        seen = cloud.version
        synced = cloud.vault
        return true
    }

    // Carimbos de 200 dias atrás até 1 ano à frente; com [ties], poucos valores, para haver empates com conteúdo diferente.
    private fun Random.skewedVault(ties: Boolean, trash: Boolean = true): Vault {
        fun at() = if (ties) now + 365 * day - nextInt(0, 3) else nextLong(now - 200 * day, now + 365 * day)
        fun text() = if (ties) "v${nextInt(0, 3)}" else ""
        val ids = pool.shuffled(this)
        val live = ids.take(nextInt(0, 6))
        val dead = ids.drop(live.size).take(nextInt(0, 3))
        val binned = if (trash) ids.drop(live.size + dead.size).take(nextInt(0, 3)) else emptyList()
        val groups = groupPool.filter { nextBoolean() }.map { val t = at(); Group(it, "G $it ${if (ties) text() else t}", expanded = nextBoolean(), updatedAt = t) }
        val settingsAt = at()
        val clip = if (ties) CLIPBOARD_CLEAR_OPTIONS.random(this) else CLIPBOARD_CLEAR_OPTIONS[settingsAt.mod(CLIPBOARD_CLEAR_OPTIONS.size)]
        return Vault(
            accounts = live.map { val t = at(); account(it, t).copy(label = "label ${if (ties) text() else t}", groupId = null) },
            trash = binned.map { val t = at(); account(it, t).copy(label = "label ${if (ties) text() else t}", groupId = null, trashUpdatedAt = at()) }.sortedBy { it.id },
            groups = groups,
            settings = VaultSettings(clipboardClearSeconds = clip, lastBackupAt = at()),
            deleted = dead.associateWith { at() },
            orderUpdatedAt = if (ties) now + 365 * day else at(),
            settingsUpdatedAt = settingsAt,
        )
    }

    private fun assertSettles(a: Phone, b: Phone) {
        val cloud = Cloud(a.vault.syncable(), 1).also { a.seen = 1; a.synced = it.vault }
        repeat(2) { a.sync(cloud); b.sync(cloud) }
        repeat(3) {
            assertEquals(false, a.sync(cloud), "A ainda envia")
            assertEquals(false, b.sync(cloud), "B ainda envia")
        }
    }

    private val skews = listOf(0L, 365 * day, -100 * day, 10 * 60L)

    @Test
    fun twoNewPhonesWithAnyClocksStopUploading() {
        val random = Random(18122026)
        repeat(400) {
            val ties = it % 2 == 0
            assertSettles(
                Phone(random.skewedVault(ties), now + skews.random(random), old = false),
                Phone(random.skewedVault(ties), now + skews.random(random), old = false),
            )
        }
    }

    @Test
    fun aTrashOlderThan90DaysLeavesBothPhonesOnceWhateverTheirClocks() {
        val shared = Vault(
            accounts = listOf(account("id0", now)),
            trash = listOf(account("id1", now - 100 * day).copy(trashUpdatedAt = now - 95 * day)),
        )
        val fast = Phone(shared, now + 365 * day, old = false)
        val slow = Phone(shared, now - 100 * day, old = false)
        assertSettles(slow, fast)
        for (phone in listOf(fast, slow)) {
            assertEquals(emptyList(), phone.vault.trash)
            assertEquals(now - 5 * day, phone.vault.deleted["id1"])
        }
    }

    @Test
    fun aNewAndAnOldPhoneWithAnyClocksStopUploading() {
        val random = Random(20261218)
        repeat(400) {
            // A v0.3.1 carimba com o relógio de parede: empate com conteúdo diferente pede o mesmo segundo, fora daqui.
            val new = Phone(random.skewedVault(ties = false, trash = false), now + skews.random(random), old = false)
            val old = Phone(random.skewedVault(ties = false, trash = false), now + skews.random(random), old = true)
            if (it % 2 == 0) assertSettles(new, old) else assertSettles(old, new)
        }
    }
}
