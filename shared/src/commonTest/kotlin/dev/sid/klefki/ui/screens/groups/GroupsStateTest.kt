package dev.sid.klefki.ui.screens.groups

import dev.sid.klefki.model.Group
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.screens.codes.CodesItem
import dev.sid.klefki.ui.screens.codes.CodesState
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val SECRET = Base32.encode("12345678901234567890".encodeToByteArray())

@OptIn(ExperimentalCoroutinesApi::class)
class GroupsStateTest {
    private class Setup(val scope: TestScope) {
        var now = 12L
        val platform = FakePlatform()
        val repo = VaultRepository(platform.secureStore) { now }
        val codes = CodesState(repo, platform, { now }, scope.backgroundScope)
        init {
            scope.backgroundScope.launch { codes.items.collect {} }
        }

        val toasts = mutableListOf<String>()
        val groups = GroupsState(repo) { toasts += it }

        suspend fun add(issuer: String, label: String) {
            repo.add(ParsedAccount(issuer, label, TotpParams(Base32.decode(SECRET))))
            scope.runCurrent()
        }

        fun ids(issuer: String) = repo.vault.value.accounts.filter { it.issuer == issuer }.map { it.id }

        fun items() = codes.items.value
    }

    private suspend fun TestScope.setup() = Setup(this).also {
        it.repo.load()
        runCurrent()
    }

    private suspend fun Setup.googles(n: Int) = repeat(n) { add("Google", "conta$it@gmail.com") }

    @Test
    fun fiveLooseAccountsOfOneIssuerSuggestGrouping() = runTest {
        val s = setup()
        s.googles(5)
        s.add("GitHub", "sid")
        val suggestion = s.codes.suggestion.value
        assertEquals(GroupSuggestion("Google", 5), suggestion)
        assertEquals("5 contas do Google estão soltas na lista", suggestion?.text)
    }

    @Test
    fun renamingKeepsTheMembersAMergeAddedWhileItWaitedForTheLock() = runTest {
        val s = setup()
        s.add("A", "a")
        s.add("B", "b")
        val (a, b) = s.repo.vault.value.accounts.map { it.id }
        s.repo.upsertGroup(Group("g1", "Trabalho"), listOf(a))
        val gate = CompletableDeferred<Unit>()
        s.platform.secureStore.gate = gate
        val merge = launch { s.repo.applyMerged { v -> v.copy(accounts = v.accounts.map { if (it.id == b) it.copy(groupId = "g1") else it }) } }
        runCurrent()
        val rename = async { s.groups.rename("g1", "Pessoal") }
        runCurrent()

        gate.complete(Unit)
        merge.join()

        assertTrue(rename.await())
        assertEquals("Pessoal", s.repo.vault.value.groups.single().name)
        assertEquals(listOf(a, b), s.repo.vault.value.accounts.filter { it.groupId == "g1" }.map { it.id })
    }

    @Test
    fun fourLooseAccountsDoNotSuggest() = runTest {
        val s = setup()
        s.googles(4)
        assertNull(s.codes.suggestion.value)
    }

    @Test
    fun accountsAlreadyInAGroupDoNotCountForTheSuggestion() = runTest {
        val s = setup()
        s.googles(5)
        s.groups.save(null, "Pessoal", s.ids("Google").take(2))
        s.scope.runCurrent()
        assertNull(s.codes.suggestion.value)
    }

    @Test
    fun acceptingTheSuggestionCreatesTheGroupNamedAfterTheIssuer() = runTest {
        val s = setup()
        s.googles(5)
        s.add("GitHub", "sid")
        s.groups.acceptSuggestion(s.codes.suggestion.value!!)
        runCurrent()
        val vault = s.repo.vault.value
        val group = vault.groups.single()
        assertEquals("Google", group.name)
        assertEquals(5, vault.accounts.count { it.groupId == group.id })
        assertNull(vault.accounts.first { it.issuer == "GitHub" }.groupId)
        assertNull(s.codes.suggestion.value)
    }

    @Test
    fun dismissingTheSuggestionIsRemembered() = runTest {
        val s = setup()
        s.googles(5)
        s.groups.dismissSuggestion()
        runCurrent()
        assertTrue(s.repo.vault.value.settings.groupSuggestionDismissed)
        assertNull(s.codes.suggestion.value)
    }

    @Test
    fun deletingAGroupKeepsItsAccountsLoose() = runTest {
        val s = setup()
        s.googles(3)
        s.groups.save(null, "Google", s.ids("Google"))
        val id = s.repo.vault.value.groups.single().id
        s.groups.delete(id)
        runCurrent()
        assertTrue(s.repo.vault.value.groups.isEmpty())
        assertEquals(3, s.repo.vault.value.accounts.size)
        assertTrue(s.repo.vault.value.accounts.all { it.groupId == null })
    }

    @Test
    fun groupsComeFirstAndACollapsedGroupEmitsNoAccountRows() = runTest {
        val s = setup()
        s.googles(2)
        s.add("GitHub", "sid")
        s.groups.save(null, "Google", s.ids("Google"))
        val id = s.repo.vault.value.groups.single().id
        runCurrent()
        val open = s.items()
        assertEquals(listOf("Header", "Google", "Google", "GitHub"), open.map { (it as? CodesItem.Row)?.account?.issuer ?: "Header" })
        val header = open.first() as CodesItem.Header
        assertEquals("Google", header.singleIssuer)
        assertEquals(2, header.count)

        s.groups.toggle(id)
        runCurrent()
        val closed = s.items()
        assertEquals(2, closed.size)
        assertTrue(closed[0] is CodesItem.Header)
        assertEquals("GitHub", (closed[1] as CodesItem.Row).account.issuer)
    }

    @Test
    fun mixedGroupHasNoSingleIssuerAndRowsKnowIt() = runTest {
        val s = setup()
        s.add("Google", "a@gmail.com")
        s.add("AWS", "root")
        s.groups.save(null, "Trabalho", s.repo.vault.value.accounts.map { it.id })
        runCurrent()
        assertNull((s.items().first() as CodesItem.Header).singleIssuer)
        assertTrue(s.items().filterIsInstance<CodesItem.Row>().none { it.inSingleServiceGroup })

        s.groups.save(null, "Só Google", s.ids("Google"))
        runCurrent()
        assertTrue(s.items().filterIsInstance<CodesItem.Row>().single { it.account.issuer == "Google" }.inSingleServiceGroup)
    }

    @Test
    fun collapsedGroupHeaderDoesNotChangeWhenCodesExpire() = runTest {
        val s = setup()
        s.googles(2)
        s.groups.save(null, "Google", s.ids("Google"))
        s.groups.toggle(s.repo.vault.value.groups.single().id)
        runCurrent()
        val before = s.items()

        s.now = 26
        advanceTimeBy(1_000)
        runCurrent()
        val expiring = s.items()
        s.now = 30
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(before, expiring)
        assertEquals(before, s.items())
    }

    @Test
    fun expandedStateSurvivesReloadingTheVault() = runTest {
        val s = setup()
        s.googles(2)
        s.groups.save(null, "Google", s.ids("Google"))
        s.groups.toggle(s.repo.vault.value.groups.single().id)
        runCurrent()

        val reloaded = VaultRepository(s.platform.secureStore) { s.now }
        reloaded.load()
        val codes = CodesState(reloaded, s.platform, { s.now }, backgroundScope)
        backgroundScope.launch { codes.items.collect {} }
        runCurrent()
        val header = codes.items.value.single() as CodesItem.Header
        assertEquals(false, header.group.expanded)
    }

    @Test
    fun searchFindsAccountsInsideCollapsedGroupsAndCountsThem() = runTest {
        val s = setup()
        s.add("Google", "sid@gmail.com")
        s.add("Google", "loja@gmail.com")
        s.add("Google", "x@ufpe.br")
        s.add("GitHub", "sid")
        s.groups.save(null, "Google", s.ids("Google"))
        s.groups.toggle(s.repo.vault.value.groups.single().id)
        runCurrent()

        s.codes.query.value = "gmail"
        runCurrent()
        val items = s.items()
        val header = items.first() as CodesItem.Header
        assertEquals(2, header.matched)
        assertEquals(3, header.count)
        assertEquals(true, header.group.expanded)
        assertEquals(2, items.filterIsInstance<CodesItem.Row>().size)

        s.codes.query.value = "github"
        runCurrent()
        assertTrue(s.items().none { it is CodesItem.Header })
    }

    @Test
    fun savingEditsMembershipAndKeepsTheExpandedFlag() = runTest {
        val s = setup()
        s.googles(2)
        s.add("AWS", "root")
        s.groups.save(null, "Grupo", s.ids("Google"))
        val id = s.repo.vault.value.groups.single().id
        s.groups.toggle(id)
        s.groups.save(id, "Novo nome", s.ids("AWS"))
        runCurrent()
        val vault = s.repo.vault.value
        assertEquals("Novo nome", vault.groups.single().name)
        assertEquals(false, vault.groups.single().expanded)
        assertEquals(listOf("AWS"), vault.accounts.filter { it.groupId == id }.map { it.issuer })
    }

    @Test
    fun creatingPostsAnUndoNoticeAndUndoRemovesTheGroup() = runTest {
        val s = setup()
        s.googles(2)
        s.groups.save(null, "Google", s.ids("Google"))
        val notice = s.groups.notice.value!!
        assertEquals("Grupo Google criado", notice.text)
        s.groups.undo(notice)
        runCurrent()
        assertTrue(s.repo.vault.value.groups.isEmpty())
        assertNull(s.groups.notice.value)
    }

    @Test
    fun undoingACreationPutsMovedAccountsBackInTheirOldGroup() = runTest {
        val s = setup()
        s.googles(3)
        s.add("AWS", "root")
        s.groups.save(null, "A", s.ids("Google").take(2))
        val a = s.repo.vault.value.groups.single().id
        val moved = s.ids("Google").take(2)

        s.groups.save(null, "B", moved)
        val b = s.repo.vault.value.groups.first { it.name == "B" }.id
        assertTrue(s.repo.vault.value.accounts.filter { it.id in moved }.all { it.groupId == b })
        s.groups.undo(s.groups.notice.value!!)
        runCurrent()

        val vault = s.repo.vault.value
        assertEquals(listOf("A"), vault.groups.map { it.name })
        assertTrue(vault.accounts.filter { it.id in moved }.all { it.groupId == a })
        assertNull(vault.accounts.first { it.issuer == "AWS" }.groupId)
    }

    @Test
    fun undoSkipsAnOldGroupThatNoLongerExists() = runTest {
        val s = setup()
        s.googles(2)
        s.groups.save(null, "A", s.ids("Google"))
        val a = s.repo.vault.value.groups.single().id
        s.groups.save(null, "B", s.ids("Google"))
        s.groups.delete(a)
        s.groups.undo(s.groups.notice.value!!)
        runCurrent()
        assertEquals(emptyList(), s.repo.vault.value.groups)
        assertTrue(s.repo.vault.value.accounts.all { it.groupId == null })
    }

    @Test
    fun issuerSpellingVariantsCountAsOneForSuggestionAndSingleIssuer() = runTest {
        val s = setup()
        s.add("Google", "a@gmail.com")
        s.add("google ", "b@gmail.com")
        s.add("GOOGLE", "c@gmail.com")
        s.add("Google", "d@gmail.com")
        s.add("Góogle", "e@gmail.com")
        assertEquals(GroupSuggestion("Google", 5), s.codes.suggestion.value)

        s.groups.acceptSuggestion(s.codes.suggestion.value!!)
        runCurrent()
        assertEquals(5, s.repo.vault.value.accounts.count { it.groupId != null })
        assertEquals("Google", (s.items().first() as CodesItem.Header).singleIssuer)
    }

    // Gravação que falha (disco cheio): cada ação de grupo devolve false e avisa, em vez de derrubar o app.
    @Test
    fun failedWritesReportInsteadOfCrashing() = runTest {
        val s = setup()
        s.googles(5)
        val ids = s.ids("Google")
        s.groups.save(null, "Google", ids)
        val group = s.repo.vault.value.groups.single().id
        s.groups.notice.value = null

        s.platform.secureStore.failWrites = true
        assertEquals(false, s.groups.save(null, "Novo", ids))
        assertEquals(false, s.groups.rename(group, "Outro"))
        assertEquals(false, s.groups.delete(group))
        assertEquals(false, s.groups.toggle(group))
        assertEquals(false, s.groups.dismissSuggestion())
        assertEquals(
            listOf(
                "Não foi possível salvar o grupo.",
                "Não foi possível salvar o grupo.",
                "Não foi possível excluir o grupo.",
                "Não foi possível atualizar o grupo.",
                "Não foi possível atualizar o grupo.",
            ),
            s.toasts,
        )
        assertNull(s.groups.notice.value)
    }

    @Test
    fun failedAcceptSuggestionReportsAndFailedUndoClearsTheNotice() = runTest {
        val s = setup()
        s.googles(5)
        s.platform.secureStore.failWrites = true
        assertEquals(false, s.groups.acceptSuggestion(GroupSuggestion("Google", 5)))
        assertEquals(listOf("Não foi possível salvar o grupo."), s.toasts)

        s.platform.secureStore.failWrites = false
        s.groups.save(null, "Google", s.ids("Google"))
        val notice = s.groups.notice.value!!
        s.platform.secureStore.failWrites = true
        assertEquals(false, s.groups.undo(notice))
        assertEquals("Não foi possível desfazer.", s.toasts.last())
        assertNull(s.groups.notice.value)
    }

    @Test
    fun successfulActionsReturnTrueAndStaySilent() = runTest {
        val s = setup()
        s.googles(2)
        assertEquals(true, s.groups.save(null, "Google", s.ids("Google")))
        assertEquals(true, s.groups.toggle(s.repo.vault.value.groups.single().id))
        assertEquals(emptyList(), s.toasts)
    }
}
