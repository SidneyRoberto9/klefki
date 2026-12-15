package dev.sid.klefki.ui.screens.codes

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.Vault
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Segredo ASCII "12345678901234567890" da RFC 6238 (SHA-1): em T=59 o código de 6 dígitos é 287082.
private val RFC_SECRET = Base32.encode("12345678901234567890".encodeToByteArray())

@OptIn(ExperimentalCoroutinesApi::class)
class CodesStateTest {
    private class Setup(val scope: TestScope, android13: Boolean = true) {
        var now = 59L
        val platform = FakePlatform(isAndroid13OrNewer = android13)
        val repo = VaultRepository(platform.secureStore) { now }
        val focused = MutableStateFlow(true)
        val state = CodesState(repo, platform, { now }, scope.backgroundScope, focused)

        suspend fun add(issuer: String, label: String, nickname: String? = null, secret: String = RFC_SECRET) {
            repo.add(ParsedAccount(issuer, label, TotpParams(Base32.decode(secret)), nickname))
            scope.runCurrent()
        }

        fun rows() = state.items.value.filterIsInstance<CodesItem.Row>()
    }

    private suspend fun TestScope.setup(android13: Boolean = true) = Setup(this, android13).also {
        it.repo.load()
        runCurrent()
    }

    @Test
    fun showsRfcCodeAndRenewsWhenThePeriodWindowChanges() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        assertEquals("287082", s.rows().single().code)
        assertEquals(1, s.rows().single().secondsLeft)

        s.now = 60
        advanceTimeBy(1_000)
        runCurrent()
        val row = s.rows().single()
        assertTrue(row.code != "287082")
        assertEquals(30, row.secondsLeft)
    }

    @Test
    fun queryMatchesIssuerLabelAndNicknameIgnoringCaseAndAccents() = runTest {
        val s = setup()
        s.add("GitHub", "sid@a.com")
        s.add("Google", "git@b.com")
        s.add("Figma", "x@c.com", nickname = "Meu GIT")
        s.add("Café", "y@d.com")
        s.add("Linear", "z@e.com")

        s.state.query.value = "git"
        runCurrent()
        assertEquals(listOf("GitHub", "Google", "Figma"), s.rows().map { it.account.issuer })

        s.state.query.value = "CAFE"
        runCurrent()
        assertEquals(listOf("Café"), s.rows().map { it.account.issuer })

        s.state.query.value = "café"
        runCurrent()
        assertEquals(listOf("Café"), s.rows().map { it.account.issuer })
    }

    @Test
    fun copyPutsTheCodeOnTheClipboardAndMarksTheRowFor1200ms() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.state.copy(s.rows().single().account.id)
        runCurrent()
        assertEquals(listOf("287082"), s.platform.clipboard.copied)
        assertTrue(s.rows().single().copied)

        advanceTimeBy(1_199)
        assertTrue(s.rows().single().copied)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(!s.rows().single().copied)
    }

    @Test
    fun snackbarOnlyBeforeAndroid13() = runTest {
        val old = setup(android13 = false)
        old.add("GitHub", "sid")
        val seen = mutableListOf<String>()
        old.state.snackbars.onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        old.state.copy(old.rows().single().account.id)
        runCurrent()
        assertEquals(listOf("Código copiado"), seen)

        val new = setup(android13 = true)
        new.add("GitHub", "sid")
        val none = mutableListOf<String>()
        new.state.snackbars.onEach { none += it }.launchIn(backgroundScope)
        runCurrent()
        new.state.copy(new.rows().single().account.id)
        runCurrent()
        assertEquals(emptyList(), none)
    }

    @Test
    fun clipboardIsClearedAfterTheConfiguredTimeOnlyWhileTheWindowHasFocus() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.state.copy(s.rows().single().account.id)
        advanceTimeBy(29_999)
        assertTrue(s.platform.clipboard.cleared.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("287082"), s.platform.clipboard.cleared)
    }

    @Test
    fun clearDueWhileUnfocusedHappensWhenFocusReturns() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.state.copy(s.rows().single().account.id)
        s.focused.value = false
        runCurrent()
        advanceTimeBy(31_000)
        s.now += 31
        runCurrent()
        assertTrue(s.platform.clipboard.cleared.isEmpty())

        s.focused.value = true
        runCurrent()
        assertEquals(listOf("287082"), s.platform.clipboard.cleared)
    }

    @Test
    fun invalidSecretDoesNotBreakTheList() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        val good = s.repo.vault.value.accounts.single()
        val broken = Account("bad", "Quebrado", "x", null, "!!!", HashAlgorithm.SHA1, 6, 30, null, 0L)
        s.repo.restore(Vault(accounts = listOf(broken, good)))
        runCurrent()

        val rows = s.rows()
        assertEquals(listOf("Quebrado", "GitHub"), rows.map { it.account.issuer })
        assertNull(rows[0].code)
        assertEquals("287082", rows[1].code)
    }
}
