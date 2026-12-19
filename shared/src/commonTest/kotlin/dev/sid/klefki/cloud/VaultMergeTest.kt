package dev.sid.klefki.cloud

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.Computer
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.totp.HashAlgorithm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VaultMergeTest {
    private fun acct(id: String, updatedAt: Long = 0, label: String = id, groupId: String? = null) =
        Account(id, "Issuer", label, null, "JBSWY3DPEHPK3PXP", HashAlgorithm.SHA1, 6, 30, groupId, 1L, emptyList(), updatedAt)

    private fun ids(v: Vault) = v.accounts.map { it.id }

    private val day = 24L * 3600

    // O relógio deste aparelho, bem depois de todos os carimbos dos testes: só a marca de 5 min à frente dele limita algo.
    private val now = 1_000 * day

    private fun merge(local: Vault, remote: Vault) = VaultMerge.merge(local, remote, now)

    @Test
    fun unionKeepsAccountsFromBothSides() {
        val local = Vault(accounts = listOf(acct("a")), groups = listOf(Group("g1", "G1")))
        val remote = Vault(accounts = listOf(acct("b")), groups = listOf(Group("g2", "G2")))
        val merged = merge(local, remote)
        assertEquals(listOf("a", "b"), ids(merged).sorted())
        assertEquals(listOf("g1", "g2"), merged.groups.map { it.id })
    }

    @Test
    fun thePinMergesByItsOwnStampApartFromTheAccountEdit() {
        // Um aparelho renomeou (edição mais nova), o outro fixou (pin mais novo): os dois valem.
        val local = Vault(accounts = listOf(acct("a", 20, "renomeada")))
        val remote = Vault(accounts = listOf(acct("a", 10).copy(pinned = true, pinnedUpdatedAt = 15)))
        for (merged in listOf(merge(local, remote), merge(remote, local))) {
            val a = merged.accounts.single()
            assertEquals("renomeada", a.label)
            assertEquals(true, a.pinned)
            assertEquals(15L, a.pinnedUpdatedAt)
        }
        // Desafixar depois vence o fixar de antes.
        val unpinned = Vault(accounts = listOf(acct("a", 10).copy(pinned = false, pinnedUpdatedAt = 16)))
        assertEquals(false, merge(remote, unpinned).accounts.single().pinned)
        assertEquals(false, merge(unpinned, remote).accounts.single().pinned)
    }

    @Test
    fun aPinTieIsDecidedTheSameWayOnBothSides() {
        val pinned = Vault(accounts = listOf(acct("a", 10).copy(pinned = true, pinnedUpdatedAt = 15)))
        val unpinned = Vault(accounts = listOf(acct("a", 10).copy(pinned = false, pinnedUpdatedAt = 15)))
        assertEquals(merge(pinned, unpinned).accounts, merge(unpinned, pinned).accounts)
    }

    @Test
    fun theNewerEditWins() {
        val local = Vault(accounts = listOf(acct("a", 10, "local")))
        val remote = Vault(accounts = listOf(acct("a", 20, "remote")))
        assertEquals("remote", merge(local, remote).accounts.single().label)
        assertEquals("remote", merge(remote, local).accounts.single().label)
    }

    // O desempate é pelo valor dos campos, não pelo texto que o toString() imprime: "10" < "8" como texto.
    @Test
    fun aTieIsBrokenByFieldValuesNotByTheirPrintedText() {
        val eight = Vault(accounts = listOf(acct("a", 10).copy(digits = 8)))
        val ten = Vault(accounts = listOf(acct("a", 10).copy(digits = 10)))
        assertEquals(10, merge(eight, ten).accounts.single().digits)
        assertEquals(10, merge(ten, eight).accounts.single().digits)
    }

    // No empate, quem tem apelido vence quem não tem: o desempate não joga fora um dado.
    @Test
    fun aTieKeepsTheNicknameOverNoNickname() {
        val named = Vault(accounts = listOf(acct("a", 10).copy(nickname = "Zed")))
        val bare = Vault(accounts = listOf(acct("a", 10)))
        assertEquals("Zed", merge(named, bare).accounts.single().nickname)
        assertEquals("Zed", merge(bare, named).accounts.single().nickname)
    }

    @Test
    fun aTieWithDifferentContentPicksTheSameSideOnEveryPhone() {
        val one = Vault(
            accounts = listOf(acct("a", 10, "de A"), acct("b", 10)),
            groups = listOf(Group("g", "de A", updatedAt = 5)),
            settings = VaultSettings(clipboardClearSeconds = 15),
            settingsUpdatedAt = 7,
            orderUpdatedAt = 3,
        )
        val other = Vault(
            accounts = listOf(acct("b", 10), acct("a", 10, "de B")),
            groups = listOf(Group("g", "de B", expanded = false, updatedAt = 5)),
            settings = VaultSettings(clipboardClearSeconds = 60),
            settingsUpdatedAt = 7,
            orderUpdatedAt = 3,
        )
        val ab = merge(one, other)
        val ba = merge(other, one)
        assertEquals(ab.accounts, ba.accounts)
        assertEquals(ab.groups.map { it.name }, ba.groups.map { it.name })
        assertEquals(ab.settings, ba.settings)
    }

    @Test
    fun anEditAfterTheDeleteWins() {
        val edited = Vault(accounts = listOf(acct("a", 20)))
        val deleted = Vault(deleted = mapOf("a" to 10L))
        listOf(merge(edited, deleted), merge(deleted, edited)).forEach {
            assertEquals(listOf("a"), ids(it))
        }
    }

    @Test
    fun aDeleteNewerThanTheEditRemovesTheAccount() {
        val edited = Vault(accounts = listOf(acct("a", 10), acct("b", 10)))
        val deleted = Vault(deleted = mapOf("a" to 20L))
        listOf(merge(edited, deleted), merge(deleted, edited)).forEach {
            assertEquals(listOf("b"), ids(it))
            assertEquals(mapOf("a" to 20L), it.deleted)
        }
        val sameSecond = Vault(deleted = mapOf("a" to 10L))
        assertEquals(listOf("b"), ids(merge(edited, sameSecond)))
    }

    @Test
    fun orderComesFromTheNewerSideAndKeepsTheRest() {
        val local = Vault(accounts = listOf(acct("a"), acct("b"), acct("l")), orderUpdatedAt = 5)
        val remote = Vault(accounts = listOf(acct("b"), acct("r"), acct("a")), orderUpdatedAt = 9)
        val merged = merge(local, remote)
        assertEquals(listOf("b", "r", "a", "l"), ids(merged))
        assertEquals(9L, merged.orderUpdatedAt)
        // Empate: o mesmo lado vai na frente nos dois aparelhos.
        assertEquals(ids(merge(remote, local.copy(orderUpdatedAt = 9))), ids(merge(local.copy(orderUpdatedAt = 9), remote)))
    }

    @Test
    fun settingsComeFromTheNewerSide() {
        val local = Vault(settings = VaultSettings(clipboardClearSeconds = 15), settingsUpdatedAt = 5)
        val remote = Vault(settings = VaultSettings(clipboardClearSeconds = 60), settingsUpdatedAt = 9)
        val merged = merge(local, remote)
        assertEquals(60, merged.settings.clipboardClearSeconds)
        assertEquals(9L, merged.settingsUpdatedAt)
        assertEquals(60, merge(remote, local).settings.clipboardClearSeconds)
    }

    @Test
    fun localOnlyFieldsStayLocal() {
        val cloud = CloudConfig("root", "https://s")
        val computer = Computer("c", "Chrome", "http://r", "k", 1L)
        val local = Vault(computers = listOf(computer), siteChoices = mapOf("c https://x" to "a"), cloud = cloud)
        val remote = Vault(computers = emptyList(), siteChoices = mapOf("z" to "b"), cloud = CloudConfig("other", "https://o"))
        val merged = merge(local, remote)
        assertEquals(local.computers, merged.computers)
        assertEquals(local.siteChoices, merged.siteChoices)
        assertEquals(cloud, merged.cloud)
        assertNull(merge(Vault(), remote).cloud)
    }

    @Test
    fun aGroupDeletedElsewhereUngroupsItsAccounts() {
        val local = Vault(accounts = listOf(acct("a", 5, groupId = "g")), groups = listOf(Group("g", "G", updatedAt = 5)))
        val remote = Vault(deleted = mapOf("g" to 8L))
        val merged = merge(local, remote)
        assertEquals(emptyList(), merged.groups)
        assertNull(merged.accounts.single().groupId)
    }

    @Test
    fun tombstonesOlderThan90DaysAreDropped() {
        val local = Vault(accounts = listOf(acct("fresh", 100 * day)), deleted = mapOf("old" to 5 * day, "recent" to 50 * day))
        val merged = merge(local, Vault(deleted = mapOf("older" to 6 * day)))
        assertEquals(mapOf("recent" to 50 * day), merged.deleted)
    }

    @Test
    fun restoringAVersionBringsBackDeletedAndKeepsNewAccounts() {
        val old = Vault(
            accounts = listOf(acct("a", 3, "old-a"), acct("b", 3, "old-b", groupId = "g")),
            groups = listOf(Group("g", "G", updatedAt = 3)),
        )
        val current = Vault(
            accounts = listOf(acct("b", 50, "edited-b", groupId = null), acct("n", 40)),
            deleted = mapOf("a" to 30L, "g" to 31L, "x" to 32L),
            orderUpdatedAt = 7,
        )
        val restored = VaultMerge.restoreVersion(current, old, now = 100)
        assertEquals(listOf("b", "n", "a"), ids(restored))
        assertEquals(listOf("old-b", "n", "old-a"), restored.accounts.map { it.label })
        assertEquals(listOf(100L, 40L, 100L), restored.accounts.map { it.updatedAt })
        assertEquals("g", restored.accounts.first { it.id == "b" }.groupId)
        assertEquals(listOf(Group("g", "G", updatedAt = 100)), restored.groups)
        assertEquals(mapOf("x" to 32L), restored.deleted)
        assertEquals(100L, restored.orderUpdatedAt)
    }

    @Test
    fun mergedSettingsOutsideTheUiOptionsFallBackToDefaults() {
        val forged = VaultSettings(lockAfterSeconds = Int.MAX_VALUE, clipboardClearSeconds = 0)
        val local = Vault(settings = VaultSettings(lockAfterSeconds = 60), settingsUpdatedAt = 1)
        val remote = Vault(settings = forged, settingsUpdatedAt = 2)
        val merged = merge(local, remote).settings
        assertEquals(VaultSettings().lockAfterSeconds, merged.lockAfterSeconds)
        assertEquals(VaultSettings().clipboardClearSeconds, merged.clipboardClearSeconds)
    }

    @Test
    fun aStampFromAFastClockDoesNotPruneRealTombstones() {
        val today = 200 * day
        val local = Vault(deleted = mapOf("gone" to today - 10 * day))
        val fast = Vault(accounts = listOf(acct("a", today + 365 * day)))
        val merged = VaultMerge.merge(local, fast, now = today)
        assertEquals(mapOf("gone" to today - 10 * day), merged.deleted)
    }

    @Test
    fun aStampMoreThanFiveMinutesAheadCountsAsFiveMinutesAheadForTombstones() {
        val today = 200 * day
        val local = Vault(deleted = mapOf("edge" to today + 300 - 90 * day, "older" to today + 299 - 90 * day))
        val fast = Vault(accounts = listOf(acct("a", today + day)))
        assertEquals(mapOf("edge" to today + 300 - 90 * day), VaultMerge.merge(local, fast, now = today).deleted)
    }

    @Test
    fun theLastBackupAndTheCloudQuestionStayOnThisPhone() {
        val local = Vault(
            settings = VaultSettings(lastBackupAt = 100, lastBackupAccounts = 3, cloudAskDismissed = false),
            settingsUpdatedAt = 5,
        )
        val remote = Vault(
            settings = VaultSettings(clipboardClearSeconds = 60, lastBackupAt = 900, lastBackupAccounts = 9, cloudAskDismissed = true),
            settingsUpdatedAt = 9,
        )
        assertEquals(
            VaultSettings(clipboardClearSeconds = 60, lastBackupAt = 100, lastBackupAccounts = 3, cloudAskDismissed = false),
            merge(local, remote).settings,
        )
    }

    @Test
    fun aGroupKeepsThisPhonesExpandedStateWhenTheOtherSideWins() {
        val local = Vault(groups = listOf(Group("g", "G", expanded = false, updatedAt = 5)))
        val remote = Vault(groups = listOf(Group("g", "Trabalho", expanded = true, updatedAt = 9)))
        assertEquals(listOf(Group("g", "Trabalho", expanded = false, updatedAt = 9)), merge(local, remote).groups)
    }

    @Test
    fun anEditMadeAfterADeleteWinsEvenWhenTheAccountIsAheadOfBothClocks() = kotlinx.coroutines.test.runTest {
        val start = Vault(accounts = listOf(acct("x", 1_000)))
        fun phone() = dev.sid.klefki.vault.VaultRepository(dev.sid.klefki.testing.FakeSecureStore(dev.sid.klefki.vault.VaultCodec.encode(start))) { 500L }
        val deleter = phone().also { it.load() }
        val editor = phone().also { it.load() }
        deleter.delete("x")
        editor.updateAccount("x") { it.copy(label = "depois") } // uma hora depois, sem ter visto a exclusão: mesmo carimbo + 1
        assertEquals(listOf("depois"), merge(deleter.vault.value, editor.vault.value).accounts.map { it.label })
        assertEquals(listOf("depois"), merge(editor.vault.value, deleter.vault.value).accounts.map { it.label })
    }

    // ---- Lixeira (esquema 2): entrar e sair dela tem carimbo próprio, à parte da edição e do fixar.

    private fun trashed(id: String, updatedAt: Long, at: Long, label: String = id) = acct(id, updatedAt, label).copy(trashUpdatedAt = at)

    @Test
    fun aTrashedAccountLeavesTheListOnBothSides() {
        val local = Vault(accounts = listOf(acct("a", 10), acct("b", 10)))
        val remote = Vault(accounts = listOf(acct("a", 10)), trash = listOf(trashed("b", 10, at = 20)))
        for (merged in listOf(merge(local, remote), merge(remote, local))) {
            assertEquals(listOf("a"), ids(merged))
            assertEquals(listOf("b"), merged.trash.map { it.id })
            assertEquals(emptyMap(), merged.deleted)
        }
    }

    @Test
    fun aLaterRestoreWinsOverTheTrashAndALaterTrashOverTheRestore() {
        val inTrash = Vault(trash = listOf(trashed("a", 10, at = 20)))
        val restored = Vault(accounts = listOf(acct("a", 30).copy(trashUpdatedAt = 30)))
        assertEquals(listOf("a"), ids(merge(inTrash, restored)))
        assertEquals(listOf("a"), ids(merge(restored, inTrash)))
        val trashedAgain = Vault(trash = listOf(trashed("a", 30, at = 40)))
        assertEquals(emptyList(), ids(merge(restored, trashedAgain)))
        assertEquals(listOf("a"), merge(trashedAgain, restored).trash.map { it.id })
    }

    @Test
    fun anEditOrAPinOnATrashedAccountDoesNotBringItBack() {
        // O outro aparelho editou e fixou depois de a conta ir para a lixeira, sem ter visto: a edição entra, a conta fica na lixeira.
        val inTrash = Vault(trash = listOf(trashed("a", 10, at = 20)))
        val edited = Vault(accounts = listOf(acct("a", 50, "editada").copy(pinned = true, pinnedUpdatedAt = 50)))
        for (merged in listOf(merge(inTrash, edited), merge(edited, inTrash))) {
            assertEquals(emptyList(), ids(merged))
            val a = merged.trash.single()
            assertEquals("editada", a.label)
            assertEquals(true, a.pinned)
            assertEquals(20L, a.trashUpdatedAt)
        }
    }

    @Test
    fun aTrashTieIsDecidedTheSameWayOnBothSides() {
        val inTrash = Vault(trash = listOf(trashed("a", 10, at = 20)))
        val out = Vault(accounts = listOf(acct("a", 10).copy(trashUpdatedAt = 20)))
        assertEquals(merge(inTrash, out).trash, merge(out, inTrash).trash)
        assertEquals(listOf("a"), merge(out, inTrash).trash.map { it.id })
    }

    @Test
    fun theTrashIsPurgedNinetyDaysAfterByTheNewestStampNotByTheClock() {
        val old = Vault(trash = listOf(trashed("old", 5, at = 10)))
        val newer = Vault(accounts = listOf(acct("x", 10 + 90 * day)))
        // 90 dias exatos ainda ficam; um segundo depois, a conta sai e vira marca de apagado em todo aparelho igual.
        assertEquals(listOf("old"), merge(old, newer).trash.map { it.id })
        val later = Vault(accounts = listOf(acct("x", 11 + 90 * day)))
        for (merged in listOf(merge(old, later), merge(later, old))) {
            assertEquals(emptyList(), merged.trash)
            assertEquals(mapOf("old" to 10 + 90 * day), merged.deleted)
        }
        // Só o relógio deste aparelho adiantado não basta.
        assertEquals(listOf("old"), VaultMerge.merge(old, old, now = 10 + 400 * day).trash.map { it.id })
    }

    @Test
    fun restoringAPreviousVersionTakesItsAccountsOutOfTheTrash() {
        val current = Vault(accounts = listOf(acct("b", 10)), trash = listOf(trashed("a", 10, at = 20)))
        val old = Vault(accounts = listOf(acct("a", 5)))
        val restored = VaultMerge.restoreVersion(current, old, now = 30)
        assertEquals(listOf("b", "a"), ids(restored))
        assertEquals(emptyList(), restored.trash)
        // O carimbo da lixeira passa o de antes: o outro aparelho, que ainda a tem na lixeira, recebe a conta de volta.
        assertEquals(setOf("a", "b"), ids(merge(current, restored)).toSet())
        assertEquals(emptyList(), merge(current, restored).trash)
    }
}
