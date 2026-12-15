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
import dev.sid.klefki.ui.screens.codes.CodesState
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
        assertEquals(before.copy(issuer = "GitHub Inc", label = "sid", nickname = "Pessoal"), after)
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
    fun savingReportsAFailureInsteadOfThrowingForASecretThatDoesNotWork() = runTest {
        val s = Setup(this)
        val broken = Account("bad", "DigitalOcean", "sid", null, "1!?", HashAlgorithm.SHA1, 6, 30, null, 1L)
        s.platform.secureStore.bytes = VaultCodec.encode(Vault(accounts = listOf(broken)))
        s.repo.load()
        assertFalse(s.account.save(EditForm(s.first(), nickname = "x")))
        assertNull(s.first().nickname)
    }

    @Test
    fun deletingRemovesTheAccountAndUndoPutsItBackAtTheSameSpot() = runTest {
        val s = setup()
        s.add("A", "a")
        s.add("B", "b")
        s.add("C", "c")
        val b = s.accounts()[1]
        s.account.delete(b.id)
        assertEquals(listOf("A", "C"), s.accounts().map { it.issuer })
        val notice = s.account.deleted.value
        assertEquals(DeletedAccount(b, 1), notice)
        s.account.undoDelete(notice!!)
        assertEquals(listOf("A", "B", "C"), s.accounts().map { it.issuer })
        assertEquals(b, s.accounts()[1])
        assertNull(s.account.deleted.value)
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
    fun movingFollowsTheRepositoryOrder() = runTest {
        val s = setup()
        s.add("A", "a")
        s.add("B", "b")
        s.add("C", "c")
        s.account.move(s.accounts()[2].id, 0)
        assertEquals(listOf("C", "A", "B"), s.accounts().map { it.issuer })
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

    @Test
    fun copyingTheSecretIsSensitiveAndTheClipboardIsClearedLater() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        val codes = CodesState(s.repo, s.platform, { s.now }, backgroundScope)
        runCurrent()
        codes.copySecret(SECRET)
        assertEquals(listOf(SECRET), s.platform.clipboard.copied)
        advanceTimeBy(29_000)
        assertTrue(s.platform.clipboard.cleared.isEmpty())
        advanceTimeBy(2_000)
        assertEquals(listOf(SECRET), s.platform.clipboard.cleared)
    }
}
