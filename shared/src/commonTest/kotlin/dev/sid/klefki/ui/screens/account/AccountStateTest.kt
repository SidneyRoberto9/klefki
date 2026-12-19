package dev.sid.klefki.ui.screens.account

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Group
import dev.sid.klefki.model.Vault
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.screens.codes.CodesItem
import dev.sid.klefki.ui.screens.codes.CodesState
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val SECRET = Base32.encode("12345678901234567890".encodeToByteArray())

@OptIn(ExperimentalCoroutinesApi::class)
class AccountStateTest {
    private class Setup(val scope: TestScope) {
        var now = 12L
        val platform = FakePlatform()
        val repo = VaultRepository(platform.secureStore) { now }
        val account = AccountState(repo, platform)

        suspend fun add(issuer: String, label: String, nickname: String? = null) {
            repo.add(ParsedAccount(issuer, label, TotpParams(Base32.decode(SECRET)), nickname))
        }

        fun accounts() = repo.vault.value.accounts

        fun first() = accounts().first()
    }

    private suspend fun TestScope.setup() = Setup(this).also { it.repo.load() }

    @Test
    fun savingTheEditPersistsTheNamesTrimmedAndKeepsTheSecret() = runTest {
        val s = setup()
        s.add("GitHub", "sidneyroberto9")
        val before = s.first()
        val saved = s.account.save(EditForm(before, issuer = " GitHub Inc ", label = "sid ", nickname = " Pessoal "))
        assertTrue(saved)
        val after = s.first()
        assertEquals(listOf("GitHub Inc", "sid", "Pessoal"), listOf(after.issuer, after.label, after.nickname))
        assertEquals(before.copy(issuer = "GitHub Inc", label = "sid", nickname = "Pessoal"), after.copy(updatedAt = before.updatedAt))
    }

    // A merge from the cloud lands while the edit waits for the vault lock: the edit must not write back the old account.
    @Test
    fun anEditKeepsAFieldAMergeChangedWhileItWaitedForTheLock() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        val gate = CompletableDeferred<Unit>()
        s.platform.secureStore.gate = gate
        val merge = launch { s.repo.applyMerged { v -> v.copy(accounts = v.accounts.map { it.copy(sites = listOf("https://github.com")) }) } }
        runCurrent()
        val edit = async { s.account.save(EditForm(s.first(), nickname = "Pessoal")) }
        runCurrent()

        gate.complete(Unit)
        merge.join()

        assertTrue(edit.await())
        assertEquals(listOf("Pessoal", listOf("https://github.com")), listOf(s.first().nickname, s.first().sites))
    }

    @Test
    fun movingToAGroupKeepsTheMembersAMergeAddedWhileItWaited() = runTest {
        val s = setup()
        s.add("A", "a")
        s.add("B", "b")
        s.add("C", "c")
        val (a, b, c) = s.accounts().map { it.id }
        s.repo.upsertGroup(Group("g1", "Trabalho"), listOf(a))
        val gate = CompletableDeferred<Unit>()
        s.platform.secureStore.gate = gate
        val merge = launch { s.repo.applyMerged { v -> v.copy(accounts = v.accounts.map { if (it.id == b) it.copy(groupId = "g1") else it }) } }
        runCurrent()
        val move = async { s.account.moveToGroup(c, "g1") }
        runCurrent()

        gate.complete(Unit)
        merge.join()

        assertTrue(move.await())
        assertEquals(listOf(a, b, c), s.accounts().filter { it.groupId == "g1" }.map { it.id })
    }

    // Uma fusão da nuvem muda o apelido enquanto a tela está aberta: quem não digitou nele não o desfaz ao salvar.
    @Test
    fun savingLeavesAFieldTheUserDidNotTouchAsTheMergeLeftIt() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        val form = EditForm(s.first(), label = "sid pessoal")
        s.repo.applyMerged { v -> v.copy(accounts = v.accounts.map { it.copy(nickname = "da nuvem") }) }

        assertTrue(s.account.save(form))

        assertEquals(listOf("sid pessoal", "da nuvem"), listOf(s.first().label, s.first().nickname))
    }

    @Test
    fun aBackgroundChangeIsNotAnEditByTheUser() {
        val old = Account("a", "GitHub", "sid", null, SECRET, HashAlgorithm.SHA1, 6, 30, null, 1L)
        val changed = old.copy(label = "da nuvem", nickname = "Pessoal")
        val untouched = EditForm(old)
        assertFalse(untouched.touched)
        assertFalse(untouched.rebase(changed).touched)
        assertEquals("da nuvem", untouched.rebase(changed).label)

        val typed = EditForm(old, nickname = "meu").rebase(changed)
        assertTrue(typed.touched)
        assertEquals(listOf("da nuvem", "meu"), listOf(typed.label, typed.nickname))
    }

    @Test
    fun aBlankNicknameClearsIt() = runTest {
        val s = setup()
        s.add("GitHub", "sid", nickname = "Pessoal")
        assertTrue(s.account.save(EditForm(s.first(), nickname = "  ")))
        assertNull(s.first().nickname)
    }

    @Test
    fun theFormSavesOnlyWhenTheServiceIsNamedAndSomethingChanged() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        val form = EditForm(s.first())
        assertFalse(form.canSave)
        assertFalse(form.copy(issuer = " GitHub ").canSave)
        assertFalse(form.copy(nickname = "  ").canSave)
        assertTrue(form.copy(nickname = "Pessoal").canSave)
        assertTrue(form.copy(label = "outra").canSave)
        assertFalse(form.copy(issuer = "  ", nickname = "Pessoal").canSave)
        assertTrue(form.copy(issuer = "  ").issuerMissing)
    }

    @Test
    fun anAccountWithAnInvalidSecretCanBeRenamedButNeverGetsANewInvalidSecret() = runTest {
        val s = Setup(this)
        val broken = Account("bad", "DigitalOcean", "sid", null, "1!?", HashAlgorithm.SHA1, 6, 30, null, 1L)
        s.platform.secureStore.bytes = VaultCodec.encode(Vault(accounts = listOf(broken)))
        s.repo.load()
        assertTrue(s.account.save(EditForm(s.first(), nickname = "x")))
        assertEquals("x", s.first().nickname)
        assertEquals("1!?", s.first().secretBase32)
    }

    @Test
    fun savingReportsAFailureInsteadOfThrowingWhenTheAccountIsGone() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        val form = EditForm(s.first(), nickname = "x")
        s.account.delete(s.first().id)
        assertFalse(s.account.save(form))
    }

    @Test
    fun deletingMovesTheAccountToTheTrashAndUndoPutsItBackAtTheSameSpot() = runTest {
        val s = setup()
        s.add("A", "a")
        s.add("B", "b")
        s.add("C", "c")
        val b = s.accounts()[1]
        s.account.delete(b.id)
        assertEquals(listOf("A", "C"), s.accounts().map { it.issuer })
        assertEquals(listOf(b.id), s.repo.vault.value.trash.map { it.id })
        assertEquals(emptyMap(), s.repo.vault.value.deleted)
        val notice = s.account.deleted.value
        assertEquals(DeletedAccount(b, 1), notice)
        s.account.undoDelete(notice!!)
        assertEquals(listOf("A", "B", "C"), s.accounts().map { it.issuer })
        assertEquals(emptyList(), s.repo.vault.value.trash)
        assertEquals(b, s.accounts()[1].copy(updatedAt = b.updatedAt, trashUpdatedAt = b.trashUpdatedAt)) // só os carimbos andam
        assertNull(s.account.deleted.value)
    }

    @Test
    fun theTrashRestoresDeletesForeverAndEmpties() = runTest {
        val s = setup()
        s.add("A", "a")
        s.add("B", "b")
        s.add("C", "c")
        val (a, b, c) = s.accounts()
        listOf(a, b, c).forEach { s.account.delete(it.id) }
        assertTrue(s.account.restore(b.id))
        assertEquals(listOf("B"), s.accounts().map { it.issuer })
        assertTrue(s.account.deleteForever(a.id))
        assertEquals(listOf(c.id), s.repo.vault.value.trash.map { it.id })
        assertTrue(a.id in s.repo.vault.value.deleted)
        assertTrue(s.account.emptyTrash())
        assertEquals(emptyList(), s.repo.vault.value.trash)
        assertTrue(c.id in s.repo.vault.value.deleted)
    }

    @Test
    fun twoDeletionsInARowAreBothUndoable() = runTest {
        val s = setup()
        s.add("A", "a")
        s.add("B", "b")
        s.add("C", "c")
        val (a, b) = s.accounts()
        s.account.delete(a.id)
        s.account.delete(b.id)
        assertEquals(b, s.account.deleted.value?.account)
        s.account.undoDelete(s.account.deleted.value!!)
        assertEquals(a, s.account.deleted.value?.account)
        s.account.undoDelete(s.account.deleted.value!!)
        assertNull(s.account.deleted.value)
        assertEquals(listOf("A", "B", "C"), s.accounts().map { it.issuer })
    }

    @Test
    fun deletingAnAccountWithAnInvalidSecretWorks() = runTest {
        val s = Setup(this)
        val broken = Account("bad", "DigitalOcean", "sid", null, "1!?", HashAlgorithm.SHA1, 6, 30, null, 1L)
        s.platform.secureStore.bytes = VaultCodec.encode(Vault(accounts = listOf(broken)))
        s.repo.load()
        s.account.delete("bad")
        assertTrue(s.accounts().isEmpty())
        s.account.undoDelete(s.account.deleted.value!!)
        assertEquals(listOf("bad"), s.accounts().map { it.id })
    }

    @Test
    fun deletingMarksTheRowWhileItIsLeavingAndFailureLeavesTheAccount() = runTest {
        val s = setup()
        s.add("A", "a")
        val id = s.first().id
        val gate = CompletableDeferred<Unit>()
        s.platform.secureStore.gate = gate
        val job = launch { s.account.delete(id) }
        runCurrent()
        assertEquals(id, s.account.deleting.value)
        gate.complete(Unit)
        advanceUntilIdle()
        job.join()
        assertNull(s.account.deleting.value)
        assertEquals(id, s.account.deleted.value?.account?.id)

        s.add("B", "b")
        s.platform.secureStore.gate = null
        s.platform.secureStore.failWrites = true
        assertFalse(s.account.delete(s.first().id))
        assertNull(s.account.deleting.value)
        assertEquals(1, s.accounts().size)
    }

    private suspend fun Setup.mixed(): Triple<String, String, String> {
        add("A", "a")
        add("B", "b")
        add("C", "c")
        val (a, b, c) = accounts().map { it.id }
        repo.upsertGroup(Group("g1", "Um"), listOf(a, c))
        return Triple(a, b, c)
    }

    @Test
    fun theReorderBlocksFollowTheOrderTheCodesListShows() = runTest {
        val s = setup()
        s.mixed()
        s.add("D", "d")
        val d = s.accounts().last().id
        s.repo.upsertGroup(Group("g0", "Zero"), listOf(d))
        s.repo.upsertGroup(Group("empty", "Vazio"), emptyList())
        val codes = CodesState(s.repo, s.platform, { s.now }, backgroundScope)
        backgroundScope.launch { codes.items.collect {} }
        runCurrent()
        val shown = codes.items.value.filterIsInstance<CodesItem.Row>().map { it.account.id }
        val blocks = s.repo.vault.value.reorderBlocks()
        assertEquals(shown, blocks.flatMap { it.ids })
        assertEquals(listOf("g1", "g0", null), blocks.map { it.group?.id })
    }

    @Test
    fun pinnedAccountsComeFirstInTheCodesListAndInTheirOwnReorderBlock() = runTest {
        val s = setup()
        val (a, b, c) = s.mixed()
        s.add("D", "d")
        val d = s.accounts().last().id
        assertTrue(s.account.setPinned(d, true))
        assertTrue(s.account.setPinned(c, true))
        val codes = CodesState(s.repo, s.platform, { s.now }, backgroundScope)
        backgroundScope.launch { codes.items.collect {} }
        runCurrent()
        // Fixadas no topo na ordem manual (c antes de d), fora do grupo; depois o grupo sem elas; depois as soltas.
        val items = codes.items.value
        assertEquals(listOf(c, d, a, b), items.filterIsInstance<CodesItem.Row>().map { it.account.id })
        assertEquals(listOf(false, false, true, false), items.filterIsInstance<CodesItem.Row>().map { it.inGroup })
        assertEquals(1, items.filterIsInstance<CodesItem.Header>().single().count)
        val blocks = s.repo.vault.value.reorderBlocks()
        assertEquals(listOf(listOf(c, d), listOf(a), listOf(b)), blocks.map { it.ids })
        assertEquals(listOf(true, false, false), blocks.map { it.pinned })

        assertTrue(s.account.reorder(d, listOf(d, c)))
        assertTrue(s.account.setPinned(c, false))
        runCurrent()
        assertEquals(listOf(d, a, c, b), codes.items.value.filterIsInstance<CodesItem.Row>().map { it.account.id })
    }

    @Test
    fun reorderingInsideAGroupIsSavedAndTheCodesListShowsIt() = runTest {
        val s = setup()
        val (a, b, c) = s.mixed()
        val codes = CodesState(s.repo, s.platform, { s.now }, backgroundScope)
        backgroundScope.launch { codes.items.collect {} }
        assertTrue(s.account.reorder(c, listOf(c, a)))
        runCurrent()
        assertEquals(listOf(c, a, b), s.accounts().map { it.id })
        assertEquals(listOf(c, a, b), codes.items.value.filterIsInstance<CodesItem.Row>().map { it.account.id })
        assertTrue(s.account.reorder(c, listOf(a, c)))
        runCurrent()
        assertEquals(listOf(a, c, b), codes.items.value.filterIsInstance<CodesItem.Row>().map { it.account.id })
    }

    @Test
    fun reorderingNeverChangesGroupsOrCrossesTheBlock() = runTest {
        val s = setup()
        val (a, b, c) = s.mixed()
        val before = s.accounts().associate { it.id to it.groupId }
        assertTrue(s.account.reorder(a, listOf(c, a)))
        assertEquals(before, s.accounts().associate { it.id to it.groupId })
        assertEquals(listOf(listOf(c, a), listOf(b)), s.repo.vault.value.reorderBlocks().map { it.ids })
        assertFalse(s.account.reorder(a, listOf("ghost", a)))
    }

    @Test
    fun movingToAGroupAndOutKeepsTheOtherMembers() = runTest {
        val s = setup()
        s.add("A", "a")
        s.add("B", "b")
        s.add("C", "c")
        val (a, b, c) = s.accounts().map { it.id }
        s.repo.upsertGroup(Group("g1", "Um"), listOf(a))
        s.repo.upsertGroup(Group("g2", "Dois"), listOf(b))
        assertTrue(s.account.moveToGroup(c, "g1"))
        assertEquals(mapOf(a to "g1", b to "g2", c to "g1"), s.accounts().associate { it.id to it.groupId })
        assertTrue(s.account.moveToGroup(a, "g2"))
        assertEquals(mapOf(a to "g2", b to "g2", c to "g1"), s.accounts().associate { it.id to it.groupId })
        assertTrue(s.account.moveToGroup(b, null))
        assertEquals(mapOf(a to "g2", b to null, c to "g1"), s.accounts().associate { it.id to it.groupId })
    }

    @Test
    fun showingTheSecretAsksForAuthenticationEveryTimeAndNamesTheAccount() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        val account = s.first()
        assertEquals(AuthResult.Success, s.account.authenticate(account))
        s.platform.biometric.result = AuthResult.Canceled
        assertEquals(AuthResult.Canceled, s.account.authenticate(account))
        assertEquals(List(2) { "Ver segredo do GitHub" to "Confirme com a digital ou o PIN" }, s.platform.biometric.prompts)
    }

    // O erro do sistema (sensor ocupado) volta como Error, para a tela avisar; não vira cancelamento nem sucesso.
    @Test
    fun aSystemErrorOnShowingTheSecretIsReturnedAsAnError() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.platform.biometric.result = AuthResult.Error("sensor bloqueado")

        assertEquals(AuthResult.Error("sensor bloqueado"), s.account.authenticate(s.first()))
    }

    @Test
    fun copyingTheSecretIsSensitiveAndTheClipboardIsClearedLater() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        val codes = CodesState(s.repo, s.platform, { s.now }, backgroundScope)
        backgroundScope.launch { codes.items.collect {} }
        runCurrent()
        codes.copySecret(SECRET)
        assertEquals(listOf(SECRET), s.platform.clipboard.copied)
        advanceTimeBy(29_000)
        assertTrue(s.platform.clipboard.cleared.isEmpty())
        advanceTimeBy(2_000)
        assertEquals(listOf(SECRET), s.platform.clipboard.cleared)
    }
}
