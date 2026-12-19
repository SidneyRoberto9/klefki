package dev.sid.klefki.vault

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.cloud.VaultMerge
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Grava no disco e só então espera [release]: como um arquivo já escrito cuja volta é cancelada (withContext(IO) devolve CancellationException).
private class SlowAckStore(var bytes: ByteArray? = null) : SecureStore {
    val release = kotlinx.coroutines.CompletableDeferred<Unit>()
    val written = kotlinx.coroutines.CompletableDeferred<Unit>()

    override suspend fun read() = bytes

    override suspend fun quarantine() = Unit

    override suspend fun write(bytes: ByteArray) {
        this.bytes = bytes
        written.complete(Unit)
        release.await()
    }
}

class VaultRepositoryTest {
    private fun parsed(issuer: String, label: String, secret: String = "JBSWY3DPEHPK3PXP") =
        ParsedAccount(issuer, label, TotpParams(Base32.decode(secret)))

    private fun repo(store: SecureStore) = VaultRepository(store) { 1_000L }

    private suspend fun VaultRepository.addAll(vararg names: String) = names.map {
        (add(parsed(it, it, Base32.encode(it.encodeToByteArray()))) as AddResult.Added).account
    }

    @Test
    fun addAndReloadPreservesEverything() = runTest {
        val store = FakeSecureStore()
        val r = repo(store)
        assertEquals(LoadResult.Empty, r.load())
        val added = (r.add(parsed("GitHub", "sid")) as AddResult.Added).account
        r.updateSettings { VaultSettings(clipboardClearSeconds = 15, blockScreenshots = false) }
        r.upsertGroup(Group("g1", "Trabalho", expanded = false), listOf(added.id))

        val reloaded = repo(store)
        assertEquals(LoadResult.Ok, reloaded.load())
        assertEquals(r.vault.value, reloaded.vault.value)
        assertEquals(1_000L, reloaded.vault.value.accounts.single().createdAt)
        assertEquals("g1", reloaded.vault.value.accounts.single().groupId)
        assertEquals(15, reloaded.vault.value.settings.clipboardClearSeconds)
    }

    @Test
    fun duplicateReturnsExistingAndDoesNotWrite() = runTest {
        val store = FakeSecureStore()
        val r = repo(store)
        r.load()
        val first = (r.add(parsed("GitHub", "sid")) as AddResult.Added).account
        val writes = store.writes
        val second = r.add(parsed("GitHub", "sid", "jbswy3dpehpk3pxp"))
        assertEquals(AddResult.Duplicate(first), second)
        assertEquals(writes, store.writes)
        assertIs<AddResult.Added>(r.add(parsed("GitHub", "outro")))
    }

    @Test
    fun computersAndSiteChoicesPersistAndOldVaultsStillLoad() = runTest {
        val store = FakeSecureStore("""{"version":1,"accounts":[],"groups":[]}""".encodeToByteArray())
        val r = repo(store)
        assertEquals(LoadResult.Ok, r.load())
        assertTrue(r.vault.value.computers.isEmpty())
        val c = Computer("ch", "Chrome", "http://r", "k", 5L)
        r.addComputer(c)
        r.addComputer(c.copy(name = "Chrome 2"))
        r.touchComputer("ch", 9L)
        r.setSiteChoice("ch https://google.com", "a1")
        r.setSiteChoice("other https://google.com", "a2")
        val reloaded = repo(store)
        reloaded.load()
        assertEquals(listOf(c.copy(name = "Chrome 2", lastRequestAt = 9L)), reloaded.vault.value.computers)
        assertEquals(mapOf("ch https://google.com" to "a1", "other https://google.com" to "a2"), reloaded.vault.value.siteChoices)
        reloaded.removeComputer("ch")
        assertTrue(reloaded.vault.value.computers.isEmpty())
        assertEquals(mapOf("other https://google.com" to "a2"), reloaded.vault.value.siteChoices)
    }

    @Test
    fun everyMutationStampsWhatItChanged() = runTest {
        var now = 1_000L
        val r = VaultRepository(FakeSecureStore()) { now }
        r.load()
        val (a, b) = r.addAll("a", "b")
        assertEquals(1_000L, a.updatedAt)

        now = 2_000L
        r.updateAccount(a.id) { it.copy(nickname = "x") }
        assertEquals(2_000L, r.vault.value.accounts.first { it.id == a.id }.updatedAt)
        assertEquals(1_000L, r.vault.value.accounts.first { it.id == b.id }.updatedAt)

        now = 3_000L
        r.addSite(b.id, "https://github.com")
        assertEquals(3_000L, r.vault.value.accounts.first { it.id == b.id }.updatedAt)
        now = 3_500L
        r.removeSite(b.id, "https://github.com")
        assertEquals(3_500L, r.vault.value.accounts.first { it.id == b.id }.updatedAt)

        now = 4_000L
        r.move(b.id, 0)
        assertEquals(4_000L, r.vault.value.orderUpdatedAt)

        now = 5_000L
        r.updateSettings { it.copy(lockAfterSeconds = 99) }
        assertEquals(5_000L, r.vault.value.settingsUpdatedAt)
        now = 5_500L
        r.updateSettings { it.copy(lastBackupAt = 5_500L, lastBackupAccounts = 1, cloudAskDismissed = true) } // só deste aparelho
        assertEquals(5_000L, r.vault.value.settingsUpdatedAt)
        assertEquals(5_500L, r.vault.value.settings.lastBackupAt)

        now = 6_000L
        r.upsertGroup(Group("g", "G"), listOf(a.id))
        assertEquals(6_000L, r.vault.value.groups.single().updatedAt)
        assertEquals(6_000L, r.vault.value.accounts.first { it.id == a.id }.updatedAt)
        now = 6_500L
        r.setGroupExpanded("g", false) // só deste aparelho: não carimba
        assertEquals(false, r.vault.value.groups.single().expanded)
        assertEquals(6_000L, r.vault.value.groups.single().updatedAt)

        now = 7_000L
        r.deleteGroup("g")
        assertEquals(mapOf("g" to 7_000L), r.vault.value.deleted)
        assertEquals(7_000L, r.vault.value.accounts.first { it.id == a.id }.updatedAt)

        now = 8_000L
        r.delete(b.id)
        assertEquals(8_000L, r.vault.value.deleted[b.id])

        now = 9_000L
        val before = r.vault.value
        r.updateAccount(r.vault.value.accounts.single().id) { it }
        r.setGroupExpanded("missing", true)
        r.updateSettings { it }
        assertEquals(before, r.vault.value)
    }

    @Test
    fun pinningStampsOnlyThePinAndNeverGoesBehindTheStampItSaw() = runTest {
        var now = 1_000L
        val r = VaultRepository(FakeSecureStore()) { now }
        r.load()
        val (a) = r.addAll("a")
        now = 2_000L
        r.setPinned(a.id, true)
        val pinned = r.vault.value.accounts.single()
        assertEquals(true, pinned.pinned)
        assertEquals(2_000L, pinned.pinnedUpdatedAt)
        assertEquals(1_000L, pinned.updatedAt)

        // Carimbo de outro aparelho adiantado: desafixar depois de vê-lo fica à frente dele.
        r.applyMerged { v -> v.copy(accounts = v.accounts.map { it.copy(pinnedUpdatedAt = 9_000L) }) }
        now = 3_000L
        r.setPinned(a.id, false)
        assertEquals(false, r.vault.value.accounts.single().pinned)
        assertEquals(9_001L, r.vault.value.accounts.single().pinnedUpdatedAt)

        val before = r.vault.value
        r.setPinned(a.id, false)
        r.setPinned("missing", true)
        assertEquals(before, r.vault.value)
    }

    @Test
    fun trashingMovesTheAccountOutAndRestoringPutsItBackWhereItWas() = runTest {
        var now = 1_000L
        val r = VaultRepository(FakeSecureStore()) { now }
        r.load()
        val (a, b, c) = r.addAll("a", "b", "c")
        now = 2_000L
        r.trash(b.id)
        assertEquals(listOf(a.id, c.id), r.vault.value.accounts.map { it.id })
        val trashed = r.vault.value.trash.single()
        assertEquals(b.copy(trashUpdatedAt = 2_000L), trashed) // só o carimbo da lixeira anda
        assertEquals(emptyMap(), r.vault.value.deleted)

        now = 3_000L
        r.restoreFromTrash(b.id, 1)
        assertEquals(listOf(a.id, b.id, c.id), r.vault.value.accounts.map { it.id })
        assertEquals(emptyList(), r.vault.value.trash)
        val back = r.vault.value.accounts[1]
        assertEquals(3_000L, back.trashUpdatedAt)
        assertEquals(3_000L, back.updatedAt)
        assertEquals(3_000L, r.vault.value.orderUpdatedAt)

        // Sem posição, volta no fim; o que não está na lixeira é ignorado.
        r.trash(a.id)
        r.restoreFromTrash(a.id)
        assertEquals(listOf(b.id, c.id, a.id), r.vault.value.accounts.map { it.id })
        val before = r.vault.value
        r.restoreFromTrash(a.id, 0)
        r.trash("missing")
        assertEquals(before, r.vault.value)
    }

    @Test
    fun deletingFromTheTrashAndEmptyingItLeaveTombstones() = runTest {
        var now = 1_000L
        val r = VaultRepository(FakeSecureStore()) { now }
        r.load()
        val (a, b, c) = r.addAll("a", "b", "c")
        now = 2_000L
        r.trash(a.id)
        r.trash(b.id)
        r.trash(c.id)
        now = 3_000L
        r.delete(a.id)
        assertEquals(setOf(b.id, c.id), r.vault.value.trash.map { it.id }.toSet())
        assertEquals(3_000L, r.vault.value.deleted[a.id])
        now = 4_000L
        r.emptyTrash()
        assertEquals(emptyList(), r.vault.value.trash)
        assertEquals(setOf(a.id, b.id, c.id), r.vault.value.deleted.keys)
        assertEquals(4_000L, r.vault.value.deleted[c.id])
    }

    @Test
    fun loadingPurgesWhatWasTrashedMoreThan90DaysAgoIntoATombstone() = runTest {
        val day = 86_400L
        fun account(id: String, trashedAt: Long) =
            Account(id, "X", id, null, "JBSWY3DPEHPK3PXP", dev.sid.klefki.totp.HashAlgorithm.SHA1, 6, 30, null, 1L, updatedAt = 500L, trashUpdatedAt = trashedAt)
        val store = FakeSecureStore(VaultCodec.encode(Vault(trash = listOf(account("old", 1_000L), account("new", 1_000L + 10 * day)))))
        val r = VaultRepository(store) { 1_000L + 91 * day }
        assertEquals(LoadResult.Ok, r.load())
        assertEquals(listOf("new"), r.vault.value.trash.map { it.id })
        assertEquals(mapOf("old" to 1_000L + 90 * day), r.vault.value.deleted)
        assertEquals(r.vault.value, VaultCodec.decode(store.bytes!!).getOrThrow())
    }

    @Test
    fun applyMergedAndSetCloudDoNotRestamp() = runTest {
        var now = 1_000L
        val r = VaultRepository(FakeSecureStore()) { now }
        r.load()
        r.addAll("a")
        now = 2_000L
        val cloud = CloudConfig("root", "https://s")
        r.setCloud { cloud }
        assertEquals(cloud, r.vault.value.cloud)
        assertEquals(1_000L, r.vault.value.accounts.single().updatedAt)
        r.applyMerged { it.copy(orderUpdatedAt = 5) }
        assertEquals(5L, r.vault.value.orderUpdatedAt)
        assertEquals(1_000L, r.vault.value.accounts.single().updatedAt)
    }

    @Test
    fun localDeletesDropTombstonesOlderThan90Days() = runTest {
        val day = 24L * 3600
        var now = 1_000L
        val store = FakeSecureStore(
            VaultCodec.encode(Vault(deleted = mapOf("old" to 1_000L, "recent" to 1_000L + 50 * day))),
        )
        val r = VaultRepository(store) { now }
        r.load()
        val (a) = r.addAll("a")
        now = 1_000L + 100 * day
        r.delete(a.id)
        assertEquals(mapOf("recent" to 1_000L + 50 * day, a.id to now), r.vault.value.deleted)
        r.upsertGroup(Group("g", "G"), emptyList())
        now += day
        r.deleteGroup("g")
        assertEquals(setOf("recent", a.id, "g"), r.vault.value.deleted.keys)
    }

    @Test
    fun restoreKeepsThePhonesOwnCloudAndIgnoresTheIncomingOne() = runTest {
        val own = CloudConfig("own-root", "https://own")
        val r = repo(FakeSecureStore(VaultCodec.encode(Vault(cloud = own))))
        r.load()
        r.restore(Vault(cloud = CloudConfig("attacker", "https://evil")))
        assertEquals(own, r.vault.value.cloud)
    }

    @Test
    fun restoreOnAPhoneWithoutCloudLeavesItOff() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        r.restore(Vault(cloud = CloudConfig("attacker", "https://evil")))
        assertNull(r.vault.value.cloud)
    }

    @Test
    fun moveReorders() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        r.addAll("a", "b", "c")
        val ids = r.vault.value.accounts.map { it.label to it.id }.toMap()
        r.move(ids.getValue("b"), 0)
        assertEquals(listOf("b", "a", "c"), r.vault.value.accounts.map { it.label })
        r.move(ids.getValue("b"), 2)
        assertEquals(listOf("a", "c", "b"), r.vault.value.accounts.map { it.label })
    }

    @Test
    fun deleteGroupKeepsAccountsUngrouped() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        val (a, b) = r.addAll("a", "b")
        r.upsertGroup(Group("g", "G"), listOf(a.id, b.id))
        r.deleteGroup("g")
        assertTrue(r.vault.value.groups.isEmpty())
        assertEquals(2, r.vault.value.accounts.size)
        assertTrue(r.vault.value.accounts.all { it.groupId == null })
    }

    @Test
    fun upsertGroupReplacesMembership() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        val (a, b) = r.addAll("a", "b")
        r.upsertGroup(Group("g", "G"), listOf(a.id))
        r.upsertGroup(Group("g", "G2"), listOf(b.id))
        val byLabel = r.vault.value.accounts.associateBy { it.label }
        assertNull(byLabel.getValue("a").groupId)
        assertEquals("g", byLabel.getValue("b").groupId)
        assertEquals(listOf("G2"), r.vault.value.groups.map { it.name })
        r.setGroupExpanded("g", false)
        assertEquals(false, r.vault.value.groups.single().expanded)
    }

    @Test
    fun updateAndDelete() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        val (a, b) = r.addAll("a", "b")
        r.updateAccount(a.id) { it.copy(nickname = "apelido") }
        assertEquals("apelido", r.vault.value.accounts.first().nickname)
        r.delete(b.id)
        assertEquals(listOf(a.id), r.vault.value.accounts.map { it.id })
    }

    @Test
    fun twoEditsToDifferentFieldsOfOneAccountBothSurvive() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        val (a) = r.addAll("a")
        val first = async { r.updateAccount(a.id) { it.copy(nickname = "Pessoal") } }
        val second = async { r.updateAccount(a.id) { it.copy(label = "outro") } }
        first.await()
        second.await()

        val saved = r.vault.value.accounts.single()
        assertEquals(listOf("Pessoal", "outro"), listOf(saved.nickname, saved.label))
    }

    @Test
    fun updatingAnAccountThatIsGoneFailsInsteadOfPretendingItSaved() = runTest {
        val store = FakeSecureStore()
        val r = repo(store)
        r.load()
        val (a) = r.addAll("a")
        r.delete(a.id)
        val writes = store.writes

        assertFailsWith<NoSuchElementException> { r.updateAccount(a.id) { it.copy(nickname = "x") } }
        assertFailsWith<NoSuchElementException> { r.updateGroupMembers("g") { it } }
        assertEquals(writes, store.writes)
    }

    @Test
    fun updateGroupMembersChangesTheMembersOfTheGroupAsItIsNow() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        val (a, b, c) = r.addAll("a", "b", "c")
        r.upsertGroup(Group("g", "Trabalho"), listOf(a.id, b.id))

        r.updateGroupMembers("g") { it - a.id + c.id + c.id }

        assertEquals(listOf(b.id, c.id), r.vault.value.accounts.filter { it.groupId == "g" }.map { it.id })
        assertNull(r.vault.value.accounts.first { it.id == a.id }.groupId)
    }

    @Test
    fun moveNextToPlacesTheAccountRightBesideTheNeighbourWhateverTheIndexes() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        val (a, b, c) = r.addAll("a", "b", "c")

        r.moveNextTo(c.id, a.id, after = false)
        assertEquals(listOf(c.id, a.id, b.id), r.vault.value.accounts.map { it.id })
        r.moveNextTo(c.id, b.id, after = true)
        assertEquals(listOf(a.id, b.id, c.id), r.vault.value.accounts.map { it.id })
        assertFailsWith<NoSuchElementException> { r.moveNextTo(c.id, "gone", after = true) }
    }

    @Test
    fun updateKeepsAnInvalidSecretWhenOnlyTheNamesChange() = runTest {
        val broken = Account("bad", "DigitalOcean", "sid", null, "1!?", HashAlgorithm.SHA1, 6, 30, null, 1L)
        val store = FakeSecureStore(VaultCodec.encode(Vault(accounts = listOf(broken))))
        val r = repo(store)
        r.load()
        r.updateAccount("bad") { it.copy(issuer = "DO", nickname = "Pessoal") }
        assertEquals(broken.copy(issuer = "DO", nickname = "Pessoal", updatedAt = 1_000L), r.vault.value.accounts.single())
        assertFailsWith<IllegalArgumentException> { r.updateAccount("bad") { it.copy(secretBase32 = "2!?") } }
        assertFailsWith<IllegalArgumentException> { r.updateAccount("bad") { it.copy(secretBase32 = "") } }
        assertEquals("DO", r.vault.value.accounts.single().issuer)
    }

    @Test
    fun restoringFromTheTrashDropsAGroupThatNoLongerExists() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        val (a, b) = r.addAll("a", "b")
        r.upsertGroup(Group("g", "G"), listOf(b.id))
        r.trash(b.id)
        r.deleteGroup("g")
        r.restoreFromTrash(b.id, 1)
        assertEquals(listOf(a.id, b.id), r.vault.value.accounts.map { it.id })
        assertNull(r.vault.value.accounts.last().groupId)
        r.upsertGroup(Group("g2", "G2"), listOf(b.id))
        r.trash(b.id)
        r.restoreFromTrash(b.id, 1)
        assertEquals("g2", r.vault.value.accounts.last().groupId)
    }

    @Test
    fun garbageIsCorruptAndNeverOverwritten() = runTest {
        val garbage = "isto não é json".encodeToByteArray()
        val store = FakeSecureStore(garbage)
        val r = repo(store)
        assertEquals(LoadResult.Corrupt, r.load())
        assertEquals(Vault(), r.vault.value)
        assertFailsWith<IllegalStateException> { r.add(parsed("GitHub", "sid")) }
        assertFailsWith<IllegalStateException> { r.updateSettings { VaultSettings() } }
        assertEquals(0, store.writes)
        assertTrue(garbage.contentEquals(store.bytes))
    }

    @Test
    fun aNewerVaultIsUnsupportedVersionAndNeverOverwritten() = runTest {
        val bytes = """{"version":3,"pinned":["a1"]}""".encodeToByteArray()
        val store = FakeSecureStore(bytes)
        val r = repo(store)
        assertEquals(LoadResult.UnsupportedVersion, r.load())
        assertFalse(r.writable)
        assertEquals(Vault(), r.vault.value)
        assertFailsWith<IllegalStateException> { r.add(parsed("GitHub", "sid")) }
        assertEquals(0, store.writes)
        assertTrue(bytes.contentEquals(store.bytes))
    }

    // DATA-001: a store that throws on read (Keystore or IO, possibly transient) is Unavailable, not Corrupt, and a
    // second load that reads opens the vault with nothing written in between.
    @Test
    fun aReadFailureIsUnavailableAndTheNextReadOpens() = runTest {
        val store = FakeSecureStore(VaultCodec.encode(Vault(accounts = listOf(Account("a1", "GitHub", "sid", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, createdAt = 1L)))))
        store.readError = Exception("Keystore indisponível")
        val r = repo(store)
        assertEquals(LoadResult.Unavailable, r.load())
        assertFalse(r.writable)
        assertEquals(0, store.writes)

        store.readError = null
        assertEquals(LoadResult.Ok, r.load())
        assertEquals(listOf("a1"), r.vault.value.accounts.map { it.id })
        assertEquals(0, store.writes)
    }

    @Test
    fun aStoreThatSaysTheBytesCannotBeDecryptedIsCorrupt() = runTest {
        val store = FakeSecureStore(byteArrayOf(1, 2, 3)).apply { readError = UnreadableVault() }
        assertEquals(LoadResult.Corrupt, repo(store).load())
    }

    // DATA-001: restoring over an unreadable vault first keeps its bytes in quarantine; a later restore over the now
    // readable vault keeps nothing more.
    @Test
    fun restoringOverCorruptQuarantinesTheUnreadableBytesFirst() = runTest {
        val unreadable = "isto não é json".encodeToByteArray()
        val store = FakeSecureStore(unreadable)
        val r = repo(store)
        assertEquals(LoadResult.Corrupt, r.load())
        r.restore(Vault())
        assertEquals(1, store.writes)
        assertEquals(1, store.quarantined.size)
        assertTrue(unreadable.contentEquals(store.quarantined.single()))

        r.restore(Vault())
        assertEquals(1, store.quarantined.size)
    }

    @Test
    fun restoringOverUnavailableQuarantinesAndAFailedQuarantineWritesNothing() = runTest {
        val store = FakeSecureStore("cofre".encodeToByteArray()).apply { readError = Exception("IO") }
        val r = repo(store)
        assertEquals(LoadResult.Unavailable, r.load())
        store.failQuarantine = true
        assertFails { r.restore(Vault()) }
        assertEquals(0, store.writes)
        assertFalse(r.writable)

        store.failQuarantine = false
        r.restore(Vault())
        assertEquals(1, store.quarantined.size)
        assertTrue(r.writable)
    }

    @Test
    fun restoreIsRefusedOverAVaultFromANewerApp() = runTest {
        val bytes = """{"version":3,"pinned":["a1"]}""".encodeToByteArray()
        val store = FakeSecureStore(bytes)
        val r = repo(store)
        assertEquals(LoadResult.UnsupportedVersion, r.load())
        assertFailsWith<IllegalStateException> { r.restore(Vault()) }
        assertEquals(0, store.writes)
        assertTrue(bytes.contentEquals(store.bytes))
        assertFalse(r.writable)
    }

    @Test
    fun aRestoreBeforeAnyLoadKeepsACopyOfWhatIsStored() = runTest {
        val stored = VaultCodec.encode(Vault())
        val store = FakeSecureStore(stored)
        repo(store).restore(Vault())
        assertTrue(stored.contentEquals(store.quarantined.single()))
    }

    // A later read failure must not turn a newer app's vault into one that a restore may replace.
    @Test
    fun aVaultFromANewerAppStaysUnsupportedThroughALaterReadFailure() = runTest {
        val store = FakeSecureStore("""{"version":3,"pinned":["a1"]}""".encodeToByteArray())
        val r = repo(store)
        assertEquals(LoadResult.UnsupportedVersion, r.load())
        store.readError = Exception("IO")
        assertEquals(LoadResult.UnsupportedVersion, r.load())
        assertFailsWith<IllegalStateException> { r.restore(Vault()) }
        assertEquals(0, store.writes)
    }

    @Test
    fun importMarksRepeatedInsteadOfDuplicating() = runTest {
        val store = FakeSecureStore()
        val r = repo(store)
        r.load()
        r.add(parsed("GitHub", "sid"))
        val result = r.importAccounts(
            listOf(parsed("GitHub", "sid"), parsed("GitLab", "sid", "GEZDGNBVGY3TQOJQ"), parsed("AWS", "root", "MFRGGZDFMZTWQ2LK")),
        )
        assertEquals(ImportResult(2, 1), result)
        assertEquals(3, r.vault.value.accounts.size)
        assertEquals(3, r.vault.value.accounts.map { it.id }.toSet().size)
    }

    @Test
    fun importDuplicatesWithinBatchAreSkipped() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        assertEquals(ImportResult(1, 1), r.importAccounts(listOf(parsed("A", "x"), parsed("A", "x"))))
    }

    @Test
    fun unknownKeyIsCorruptAndNeverOverwritten() = runTest {
        val json = VaultCodec.encode(Vault()).decodeToString().replaceFirst("{", "{\"novo\":1,")
        val store = FakeSecureStore(json.encodeToByteArray())
        val r = repo(store)
        assertIs<VaultError.Corrupt>(VaultCodec.decode(store.bytes!!).exceptionOrNull())
        assertEquals(LoadResult.Corrupt, r.load())
        assertFailsWith<IllegalStateException> { r.updateSettings { VaultSettings() } }
        assertEquals(0, store.writes)
    }

    @Test
    fun updateWithInvalidSecretThrowsAndDoesNotWrite() = runTest {
        val store = FakeSecureStore()
        val r = repo(store)
        r.load()
        val (a) = r.addAll("a")
        val writes = store.writes
        assertFailsWith<IllegalArgumentException> { r.updateAccount(a.id) { it.copy(secretBase32 = "1!?") } }
        assertFailsWith<IllegalArgumentException> { r.updateAccount(a.id) { it.copy(secretBase32 = "") } }
        assertEquals(writes, store.writes)
        assertEquals(a, r.vault.value.accounts.single())
    }

    @Test
    fun restoreRecoversCorruptVaultWithOneWrite() = runTest {
        val store = FakeSecureStore("isto não é json".encodeToByteArray())
        val r = repo(store)
        assertEquals(LoadResult.Corrupt, r.load())
        val restored = Vault(
            accounts = listOf(Account("a1", "GitHub", "sid", "apelido", "JBSWY3DPEHPK3PXP", dev.sid.klefki.totp.HashAlgorithm.SHA1, 6, 30, "g1", 5L)),
            groups = listOf(Group("g1", "Trabalho", expanded = false)),
            settings = VaultSettings(clipboardClearSeconds = 15),
        )
        r.restore(restored)
        assertEquals(1, store.writes)
        assertEquals(restored, r.vault.value)
        val reloaded = repo(store)
        assertEquals(LoadResult.Ok, reloaded.load())
        assertEquals(restored, reloaded.vault.value)
        r.updateSettings { VaultSettings() }
    }

    @Test
    fun anOldFileRestoredLosesToANewerRemoteEdit() = runTest {
        val r = repo(FakeSecureStore()).also { it.load() }
        val old = Account("a", "GitHub", "sid", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 5L, updatedAt = 5L)
        r.restore(Vault(accounts = listOf(old), orderUpdatedAt = 5L, settingsUpdatedAt = 5L))

        val remote = Vault(accounts = listOf(old.copy(secretBase32 = "GEZDGNBVGY3TQOJQ", updatedAt = 500L)))
        val merged = VaultMerge.merge(r.vault.value, remote, now = 1_000L)

        assertEquals("GEZDGNBVGY3TQOJQ", merged.accounts.single().secretBase32)
    }

    @Test
    fun restoreResetsSettingsOutsideTheUiOptions() = runTest {
        val r = repo(FakeSecureStore()).also { it.load() }
        r.restore(Vault(settings = VaultSettings(lockAfterSeconds = Int.MAX_VALUE, clipboardClearSeconds = 0, blockScreenshots = false)))
        assertEquals(VaultSettings().lockAfterSeconds, r.vault.value.settings.lockAfterSeconds)
        assertEquals(VaultSettings().clipboardClearSeconds, r.vault.value.settings.clipboardClearSeconds)
        assertFalse(r.vault.value.settings.blockScreenshots)
    }

    @Test
    fun restoreRejectsNewerVersionWithoutWriting() = runTest {
        val store = FakeSecureStore()
        val r = repo(store)
        r.load()
        assertFailsWith<IllegalArgumentException> { r.restore(Vault(version = VaultCodec.CURRENT_VERSION + 1)) }
        assertEquals(0, store.writes)
        assertEquals(Vault(), r.vault.value)
    }

    @Test
    fun restoreDropsAccountsWithUnusableParameters() = runTest {
        val store = FakeSecureStore()
        val r = repo(store)
        r.load()
        fun account(id: String, secret: String = "JBSWY3DPEHPK3PXP", digits: Int = 6, period: Int = 30) =
            Account(id, "X", id, null, secret, dev.sid.klefki.totp.HashAlgorithm.SHA1, digits, period, null, 1L)
        val good = account("good")
        r.restore(
            Vault(
                accounts = listOf(
                    good,
                    account("bad-chars", secret = "1!?"),
                    account("empty", secret = ""),
                    account("padding-only", secret = "===="),
                    account("digits", digits = 11),
                    account("period", period = 121),
                ),
            ),
        )
        assertEquals(listOf(good), r.vault.value.accounts)
        val reloaded = repo(store)
        reloaded.load()
        assertEquals(listOf(good), reloaded.vault.value.accounts)
    }

    @Test
    fun restoreFromOkReplacesEverything() = runTest {
        val store = FakeSecureStore()
        val r = repo(store)
        r.load()
        val (a) = r.addAll("a")
        r.upsertGroup(Group("g", "G"), listOf(a.id))
        r.restore(Vault())
        val restored = Vault()
        assertEquals(restored, r.vault.value)
        val reloaded = repo(store)
        reloaded.load()
        assertEquals(restored, reloaded.vault.value)
    }

    @Test
    fun isDuplicateAndAllowDuplicate() = runTest {
        val store = FakeSecureStore()
        val r = repo(store)
        r.load()
        assertEquals(false, r.isDuplicate(parsed("GitHub", "sid")))
        r.add(parsed("GitHub", "sid"))
        assertEquals(true, r.isDuplicate(parsed("GitHub", "sid", "jbswy3dpehpk3pxp")))
        assertEquals(false, r.isDuplicate(parsed("GitHub", "outro")))
        val both = r.add(parsed("GitHub", "sid"), allowDuplicate = true)
        assertIs<AddResult.Added>(both)
        assertEquals(2, r.vault.value.accounts.size)
    }

    @Test
    fun addAndImportKeepNickname() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        r.add(ParsedAccount("A", "a", TotpParams(Base32.decode("JBSWY3DPEHPK3PXP")), "Pessoal"))
        r.importAccounts(listOf(ParsedAccount("B", "b", TotpParams(Base32.decode("GEZDGNBVGY3TQOJQ")), "Trabalho")))
        assertEquals(listOf("Pessoal", "Trabalho"), r.vault.value.accounts.map { it.nickname })
    }

    @Test
    fun aVaultSavedWithoutLockAfterDecodesWithThirtySeconds() {
        val old = """{"version":1,"settings":{"clipboardClearSeconds":15,"blockScreenshots":false,"groupSuggestionDismissed":false}}"""
        val settings = VaultCodec.decode(old.encodeToByteArray()).getOrThrow().settings
        assertEquals(30, settings.lockAfterSeconds)
        assertEquals(15, settings.clipboardClearSeconds)
    }

    @Test
    fun updateSettingsAppliesTheChangeToTheLatestSettings() = runTest {
        val r = repo(FakeSecureStore())
        r.load()
        r.updateSettings { it.copy(clipboardClearSeconds = 60) }
        r.updateSettings { it.copy(lockAfterSeconds = 300) }
        assertEquals(60, r.vault.value.settings.clipboardClearSeconds)
        assertEquals(300, r.vault.value.settings.lockAfterSeconds)
    }

    @Test
    fun aVaultSavedBeforeTheLastBackupFieldsStillLoads() = runTest {
        val old = """{"version":1,"accounts":[],"groups":[],"settings":{"clipboardClearSeconds":30,"blockScreenshots":true,"groupSuggestionDismissed":false,"lockAfterSeconds":30}}"""
        val r = repo(FakeSecureStore(old.encodeToByteArray()))
        assertEquals(LoadResult.Ok, r.load())
        assertNull(r.vault.value.settings.lastBackupAt)
        assertNull(r.vault.value.settings.lastBackupAccounts)
    }

    @Test
    fun writableIsFalseBeforeLoadAndWhileCorruptAndTrueAfterRestore() = runTest {
        val r = repo(FakeSecureStore("isto não é json".encodeToByteArray()))
        assertFalse(r.writable)
        assertEquals(LoadResult.Corrupt, r.load())
        assertFalse(r.writable)
        r.restore(Vault())
        assertTrue(r.writable)
    }

    @Test
    fun cancelingWhileAMutationIsBeingWrittenLeavesMemoryAndDiskTheSame() = runTest {
        val store = SlowAckStore()
        val r = repo(store)
        r.load()
        val job = launch { r.add(parsed("GitHub", "sid")) }
        store.written.await()

        job.cancel()
        store.release.complete(Unit)
        job.join()

        val reloaded = repo(store)
        reloaded.load()
        assertEquals(reloaded.vault.value, r.vault.value)
        assertEquals(1, r.vault.value.accounts.size)
    }

    @Test
    fun cancelingWhileARestoreIsBeingWrittenLeavesMemoryAndDiskTheSame() = runTest {
        val store = SlowAckStore("isto não é json".encodeToByteArray())
        val r = repo(store)
        assertEquals(LoadResult.Corrupt, r.load())
        val restored = Vault(accounts = listOf(Account("a", "GitHub", "sid", null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, null, 1L)))
        val job = launch { r.restore(restored) }
        store.written.await()

        job.cancel()
        store.release.complete(Unit)
        job.join()

        assertEquals(restored, r.vault.value)
        assertTrue(r.writable)
        val reloaded = repo(store)
        assertEquals(LoadResult.Ok, reloaded.load())
        assertEquals(restored, reloaded.vault.value)
    }

    @Test
    fun addSiteDoesNotRepeatAndRemoveSiteDropsIt() = runTest {
        val r = repo(FakeSecureStore()).also { it.load() }
        val a = r.addAll("GitHub").single()
        r.addSite(a.id, "https://github.com")
        r.addSite(a.id, "https://github.com")
        assertEquals(listOf("https://github.com"), r.vault.value.accounts.single().sites)
        r.removeSite(a.id, "https://github.com")
        assertEquals(emptyList(), r.vault.value.accounts.single().sites)
    }

    @Test
    fun removingAComputerKeepsSites() = runTest {
        val r = repo(FakeSecureStore()).also { it.load() }
        val a = r.addAll("GitHub").single()
        r.addComputer(Computer("chan", "Chrome", "http://r", "key", 1L))
        r.addSite(a.id, "https://github.com")
        r.removeComputer("chan")
        assertEquals(listOf("https://github.com"), r.vault.value.accounts.single().sites)
    }

    @Test
    fun restoringFromTheTrashBringsTheSitesBack() = runTest {
        val r = repo(FakeSecureStore()).also { it.load() }
        val a = r.addAll("GitHub").single()
        r.addSite(a.id, "https://github.com")
        r.trash(a.id)
        r.restoreFromTrash(a.id, 0)
        assertEquals(listOf("https://github.com"), r.vault.value.accounts.single().sites)
    }
}
