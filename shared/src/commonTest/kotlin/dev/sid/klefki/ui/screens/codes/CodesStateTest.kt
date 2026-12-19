package dev.sid.klefki.ui.screens.codes

import dev.sid.klefki.model.Account
import dev.sid.klefki.model.CloudConfig
import dev.sid.klefki.model.params
import dev.sid.klefki.totp.Totp
import dev.sid.klefki.model.Vault
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        val visible = MutableStateFlow(true)
        val state = CodesState(repo, platform, { now }, scope.backgroundScope, focused, visible)

        suspend fun add(
            issuer: String,
            label: String,
            nickname: String? = null,
            secret: String = RFC_SECRET,
            period: Int = 30,
        ) {
            repo.add(ParsedAccount(issuer, label, TotpParams(Base32.decode(secret), periodSeconds = period), nickname))
            scope.runCurrent()
        }

        init {
            scope.backgroundScope.launch { state.items.collect {} }
        }

        fun rows() = state.items.value.filterIsInstance<CodesItem.Row>()

        fun code(at: Long) = Totp.code(rows().single().account.params(), at)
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
        assertEquals(1, secondsLeftIn(30, s.now))

        s.now = 60
        advanceTimeBy(1_000)
        runCurrent()
        val row = s.rows().single()
        assertTrue(row.code != "287082")
        assertEquals(30, secondsLeftIn(row.account.periodSeconds, s.now))
    }

    @Test
    fun theListStaysEqualAcrossTicksInsideAPeriod() = runTest {
        val s = setup()
        s.now = 40
        s.add("GitHub", "sid")
        s.add("Figma", "x")
        advanceTimeBy(1_000)
        runCurrent()
        val before = s.state.items.value

        s.now = 41
        advanceTimeBy(1_000)
        runCurrent()
        s.now = 42
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(before, s.state.items.value)
    }

    @Test
    fun theHmacKeyIsDecodedOncePerAccountAcrossPeriods() = runTest {
        val s = setup()
        s.now = 40
        val decodesBefore = Totp.keyDecodes
        s.add("GitHub", "sid")
        s.add("Figma", "x")
        val firstCodes = s.rows().map { it.code }

        s.now = 70
        advanceTimeBy(1_000)
        runCurrent()
        s.now = 100
        advanceTimeBy(1_000)
        runCurrent()

        assertTrue(s.rows().first().code != firstCodes.first())
        assertEquals(2, Totp.keyDecodes - decodesBefore)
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
        s.now = 45
        s.state.copy(s.rows().single().account.id)
        runCurrent()
        assertEquals(listOf(s.code(45)), s.platform.clipboard.copied)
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
        old.now = 45
        val seen = mutableListOf<String>()
        old.state.snackbars.onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        old.state.copy(old.rows().single().account.id)
        runCurrent()
        assertEquals(listOf("Código copiado"), seen)

        val new = setup(android13 = true)
        new.add("GitHub", "sid")
        new.now = 45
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
        s.now = 45
        s.state.copy(s.rows().single().account.id)
        advanceTimeBy(29_999)
        assertTrue(s.platform.clipboard.cleared.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(s.code(45)), s.platform.clipboard.cleared)
    }

    // A Activity foi destruída com a limpeza marcada: a nova (outro CodesState, mesmo processo) a cumpre no prazo.
    @Test
    fun aClearScheduledBeforeTheActivityWasDestroyedStillHappens() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.now = 45
        val old = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val first = CodesState(s.repo, s.platform, { s.now }, old, MutableStateFlow(true), MutableStateFlow(true))
        first.copy(s.rows().single().account.id)
        runCurrent()
        old.cancel()

        CodesState(s.repo, s.platform, { s.now }, backgroundScope, MutableStateFlow(true), MutableStateFlow(true))
        advanceTimeBy(30_000)
        s.now += 30
        runCurrent()

        assertEquals(listOf(s.code(45)), s.platform.clipboard.cleared)
    }

    @Test
    fun clearDueWhileUnfocusedHappensWhenFocusReturns() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.now = 45
        s.state.copy(s.rows().single().account.id)
        s.focused.value = false
        runCurrent()
        advanceTimeBy(31_000)
        s.now += 31
        runCurrent()
        assertTrue(s.platform.clipboard.cleared.isEmpty())

        s.focused.value = true
        runCurrent()
        assertEquals(listOf(s.code(45)), s.platform.clipboard.cleared)
    }

    @Test
    fun invalidSecretDoesNotBreakTheList() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        val good = s.repo.vault.value.accounts.single()
        val broken = Account("bad", "Quebrado", "x", null, "!!!", HashAlgorithm.SHA1, 6, 30, null, 0L)
        // restore() já descarta contas assim; um cofre antigo ou editado à mão chega pelo load().
        s.platform.secureStore.bytes = VaultCodec.encode(Vault(accounts = listOf(broken, good)))
        s.repo.load()
        runCurrent()

        val rows = s.rows()
        assertEquals(listOf("Quebrado", "GitHub"), rows.map { it.account.issuer })
        assertNull(rows[0].code)
        assertEquals("287082", rows[1].code)
    }

    @Test
    fun clockStopsWhileNotVisibleAndCatchesUpWhenVisibleAgain() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.visible.value = false
        runCurrent()

        s.now = 60
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("287082", s.rows().single().code)

        s.visible.value = true
        runCurrent()
        assertTrue(s.rows().single().code != "287082")
        assertEquals(30, secondsLeftIn(30, s.now))
    }

    @Test
    fun clockWakesOnTheSecondBoundary() = runTest {
        val base = 59_400L
        val platform = FakePlatform()
        val seconds = { (base + testScheduler.currentTime) / 1_000 }
        val repo = VaultRepository(platform.secureStore, seconds)
        repo.load()
        val state = CodesState(repo, platform, seconds, backgroundScope, millis = { base + testScheduler.currentTime })
        backgroundScope.launch { state.items.collect {} }
        repo.add(ParsedAccount("GitHub", "sid", TotpParams(Base32.decode(RFC_SECRET))))
        runCurrent()
        assertEquals("287082", (state.items.value.single() as CodesItem.Row).code)

        advanceTimeBy(599)
        runCurrent()
        assertEquals("287082", (state.items.value.single() as CodesItem.Row).code)
        advanceTimeBy(1)
        runCurrent()
        assertTrue((state.items.value.single() as CodesItem.Row).code != "287082")
    }

    @Test
    fun sixtySecondAccountRenewsOnItsOwnBoundary() = runTest {
        val s = setup()
        s.now = 89
        s.add("Curto", "a")
        s.add("Longo", "b", period = 60)
        advanceTimeBy(1_000)
        runCurrent()
        val before = s.rows().associate { it.account.issuer to it.code }

        s.now = 90
        advanceTimeBy(1_000)
        runCurrent()
        var rows = s.rows().associateBy { it.account.issuer }
        assertTrue(rows.getValue("Curto").code != before["Curto"])
        assertEquals(before["Longo"], rows.getValue("Longo").code)
        assertEquals(30, secondsLeftIn(rows.getValue("Curto").account.periodSeconds, s.now))
        assertEquals(30, secondsLeftIn(rows.getValue("Longo").account.periodSeconds, s.now))

        s.now = 120
        advanceTimeBy(1_000)
        runCurrent()
        rows = s.rows().associateBy { it.account.issuer }
        assertTrue(rows.getValue("Longo").code != before["Longo"])
        assertEquals(60, secondsLeftIn(rows.getValue("Longo").account.periodSeconds, s.now))
    }

    @Test
    fun focusLostAndRegainedBeforeTheDeadlineDoesNotClearEarly() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.now = 45
        s.state.copy(s.rows().single().account.id)
        s.focused.value = false
        runCurrent()
        advanceTimeBy(10_000)
        s.now += 10
        s.focused.value = true
        runCurrent()
        assertTrue(s.platform.clipboard.cleared.isEmpty())

        advanceTimeBy(19_999)
        assertTrue(s.platform.clipboard.cleared.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(s.code(45)), s.platform.clipboard.cleared)
    }

    @Test
    fun disablingTheClearDelayDropsThePendingClear() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.now = 45
        s.state.copy(s.rows().single().account.id)
        s.repo.updateSettings { it.copy(clipboardClearSeconds = 0) }
        s.state.copy(s.rows().single().account.id)
        s.focused.value = false
        runCurrent()
        s.now += 31
        advanceTimeBy(31_000)
        s.focused.value = true
        runCurrent()
        assertTrue(s.platform.clipboard.cleared.isEmpty())
    }

    @Test
    fun closingTheSearchClearsTheQuery() = runTest {
        val s = setup()
        s.state.openSearch()
        s.state.query.value = "git"
        assertTrue(s.state.searching.value)

        s.state.closeSearch()
        assertTrue(!s.state.searching.value)
        assertEquals("", s.state.query.value)
    }

    @Test
    fun copyingTheSecretWarnsThatItWasCopiedAndWillBeCleared() = runTest {
        val s = setup()
        assertEquals(
            "Segredo copiado. Cole e depois limpe a área de transferência. O Klefki também tenta limpar quando você voltar a ele.",
            s.state.copySecret("ABC"),
        )
    }

    @Test
    fun theClockDoesNotTickWithoutSubscribers() = runTest {
        val platform = FakePlatform()
        val repo = VaultRepository(platform.secureStore) { 59L }
        repo.load()
        var reads = 0
        val state = CodesState(repo, platform, { reads++; 59L }, backgroundScope)
        runCurrent()
        advanceTimeBy(10_000)
        assertEquals(0, reads)
        assertTrue(state.items.value.isEmpty())
    }

    @Test
    fun backupReminderShowsWithAccountsNoCloudAndNoBackupUntilDismissed() = runTest {
        val s = setup()
        backgroundScope.launch { s.state.backupReminder.collect {} }
        assertFalse(s.state.backupReminder.value)
        s.add("GitHub", "sid")
        assertTrue(s.state.backupReminder.value)
        s.state.dismissBackupReminder()
        runCurrent()
        assertFalse(s.state.backupReminder.value)
        assertEquals(59L, s.platform.localPrefs.values.values.single())
    }

    @Test
    fun backupReminderRulesAndThirtyDayWindows() {
        val day = 86_400L
        val withAccount = Vault(accounts = listOf(Account("a", "A", "a", null, RFC_SECRET, HashAlgorithm.SHA1, 6, 30, null, 1L)))
        val now = 100 * day
        fun due(v: Vault, dismissed: Long? = null) = backupReminderDue(v, dismissed, now)
        fun backedUp(at: Long) = withAccount.copy(settings = withAccount.settings.copy(lastBackupAt = at))
        assertFalse(due(Vault()))
        assertTrue(due(withAccount))
        assertFalse(due(backedUp(now - 29 * day)))
        assertTrue(due(backedUp(now - 30 * day)))
        assertFalse(due(withAccount, dismissed = now - 29 * day))
        assertTrue(due(withAccount, dismissed = now - 30 * day))
        assertFalse(due(withAccount.copy(cloud = CloudConfig("r", "https://x"))))
        assertTrue(due(withAccount.copy(cloud = CloudConfig("r", "https://x", enabled = false))))
    }

    @Test
    fun clockWarningShowsOnlyBeyondThirtySecondsOfOffset() = runTest {
        val s = setup()
        s.platform.networkTime.offset = 30
        s.state.checkClock()
        assertNull(s.state.clockWarning.value)
        s.platform.networkTime.offset = 40
        s.state.checkClock()
        assertTrue(s.state.clockWarning.value!!.contains("40 s"))
        s.platform.networkTime.offset = -40
        s.state.checkClock()
        assertTrue(s.state.clockWarning.value!!.contains("adiantado"))
        s.platform.networkTime.offset = 3
        s.state.checkClock()
        assertNull(s.state.clockWarning.value)
    }

    @Test
    fun aDismissedClockWarningStaysHiddenOnTheNextCheck() = runTest {
        val s = setup()
        s.platform.networkTime.offset = 40
        s.state.checkClock()
        assertTrue(s.state.clockWarning.value != null)
        s.state.dismissClockWarning()
        assertNull(s.state.clockWarning.value)
        s.state.checkClock()
        assertNull(s.state.clockWarning.value)
    }

    @Test
    fun clockWarningBeforeAndroid13FollowsAutomaticTime() = runTest {
        val old = setup(android13 = false)
        old.platform.clockSettings.autoTime = false
        old.state.checkClock()
        assertTrue(old.state.clockWarning.value != null)
        old.platform.clockSettings.autoTime = true
        old.state.checkClock()
        assertNull(old.state.clockWarning.value)
        val modern = setup()
        modern.platform.clockSettings.autoTime = false
        modern.state.checkClock()
        assertNull(modern.state.clockWarning.value)
    }

    @Test
    fun copyWithThreeSecondsLeftWaitsForTheNextPeriodAndCopiesTheNextCode() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.now = 27
        s.state.copy(s.rows().single().account.id)
        runCurrent()
        assertTrue(s.platform.clipboard.copied.isEmpty())
        s.now = 30
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(listOf(Totp.code(s.rows().single().account.params(), 30)), s.platform.clipboard.copied)
        assertTrue(s.platform.clipboard.copied.single() != Totp.code(s.rows().single().account.params(), 27))
    }

    @Test
    fun copyWithMoreThanThreeSecondsLeftIsImmediate() = runTest {
        val s = setup()
        s.add("GitHub", "sid")
        s.now = 26
        s.state.copy(s.rows().single().account.id)
        assertEquals(1, s.platform.clipboard.copied.size)
    }
}
