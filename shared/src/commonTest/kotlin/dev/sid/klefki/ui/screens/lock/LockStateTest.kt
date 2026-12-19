package dev.sid.klefki.ui.screens.lock

import dev.sid.klefki.model.VaultSettings
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.TotpParams
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LockStateTest {
    private class Setup(val scope: TestScope, val platform: FakePlatform = FakePlatform(), val visible: MutableStateFlow<Boolean> = MutableStateFlow(true)) {
        var now = 59L
        val time = TestTimeSource()
        val focused = MutableStateFlow(true)
        val app = AppState(platform, { now }, scope.backgroundScope, focused, visible, timeSource = time)
        val lock get() = app.lock

        // Fora de vista por [away] e de volta: o mesmo que onStop seguido de onStart.
        fun hideFor(away: Duration) {
            visible.value = false
            time += away
            visible.value = true
        }
    }

    private fun TestScope.setup(platform: FakePlatform = FakePlatform()) = Setup(this, platform)

    @Test
    fun successLoadsTheVaultAndReplacesTheStackWithCodes() = runTest {
        val s = setup()
        s.lock.unlock()
        runCurrent()
        assertEquals(listOf(Route.Codes), s.app.stack.value)
        assertEquals(listOf("Desbloquear Klefki" to "Use a digital ou o PIN do aparelho"), s.platform.biometric.prompts)
        // O cofre foi carregado aqui: já dá para gravar.
        s.app.repo.add(ParsedAccount("X", "y", TotpParams(Base32.decode("JBSWY3DPEHPK3PXP"))))
        assertEquals(1, s.app.repo.vault.value.accounts.size)
    }

    @Test
    fun existingVaultIsLoadedOnUnlock() = runTest {
        val platform = FakePlatform()
        val seed = VaultRepository(platform.secureStore) { 0L }
        seed.load()
        seed.add(ParsedAccount("X", "y", TotpParams(Base32.decode("JBSWY3DPEHPK3PXP"))))
        val s = setup(platform)
        assertEquals(0, s.app.repo.vault.value.accounts.size)
        s.lock.unlock()
        runCurrent()
        assertEquals(1, s.app.repo.vault.value.accounts.size)
        assertEquals(Route.Codes, s.app.route.value)
    }

    @Test
    fun canceledStaysLockedWithTheUnlockButton() = runTest {
        val s = setup(FakePlatform(biometric = dev.sid.klefki.testing.FakeBiometric(AuthResult.Canceled)))
        s.lock.unlock()
        runCurrent()
        assertEquals(LockUi.Canceled, s.lock.ui.value)
        assertEquals(Route.Lock, s.app.route.value)
        assertEquals(0, s.platform.secureStore.writes)
    }

    @Test
    fun noDeviceCredentialOffersSettingsAndContinuingWithoutLock() = runTest {
        val s = setup(FakePlatform(biometric = dev.sid.klefki.testing.FakeBiometric(AuthResult.NoDeviceCredential)))
        s.lock.unlock()
        runCurrent()
        assertEquals(LockUi.NoCredential, s.lock.ui.value)
        assertEquals(Route.Lock, s.app.route.value)

        s.lock.openSecuritySettings()
        assertEquals(1, s.platform.biometric.settingsOpened)

        s.lock.continueWithoutLock()
        runCurrent()
        assertEquals(listOf(Route.Codes), s.app.stack.value)
    }

    @Test
    fun errorShowsTheMessageAndTryingAgainCanSucceed() = runTest {
        val s = setup(FakePlatform(biometric = dev.sid.klefki.testing.FakeBiometric(AuthResult.Error("Sensor ocupado"))))
        s.lock.unlock()
        runCurrent()
        assertEquals(LockUi.Failed("Sensor ocupado"), s.lock.ui.value)
        assertEquals(Route.Lock, s.app.route.value)

        s.platform.biometric.result = AuthResult.Success
        s.lock.unlock()
        runCurrent()
        assertEquals(Route.Codes, s.app.route.value)
    }

    @Test
    fun aVaultFromANewerAppStaysOnLockAsUnsupportedVersionWithoutWriting() = runTest {
        val newer = """{"version":3,"pinned":["a1"]}""".encodeToByteArray()
        val s = setup(FakePlatform(secureStore = dev.sid.klefki.testing.FakeSecureStore(newer)))
        s.lock.unlock()
        runCurrent()
        assertEquals(LockUi.UnsupportedVersion, s.lock.ui.value)
        assertEquals(listOf(Route.Lock), s.app.stack.value)
        assertEquals(0, s.platform.secureStore.writes)
        assertContentEquals(newer, s.platform.secureStore.bytes)
    }

    @Test
    fun corruptVaultStaysOnLockWithoutWritingAndImportGoesToTheImportRoute() = runTest {
        val garbage = "isto não é json".encodeToByteArray()
        val s = setup(FakePlatform(secureStore = dev.sid.klefki.testing.FakeSecureStore(garbage)))
        s.lock.unlock()
        runCurrent()
        assertEquals(LockUi.Corrupt, s.lock.ui.value)
        assertEquals(listOf(Route.Lock), s.app.stack.value)
        assertEquals(0, s.platform.secureStore.writes)
        assertContentEquals(garbage, s.platform.secureStore.bytes)

        s.lock.importBackup()
        assertEquals(listOf(Route.Lock, Route.Import), s.app.stack.value)
        assertEquals(0, s.platform.secureStore.writes)
    }

    // DATA-001: a read that fails once is Unavailable; "Tentar de novo" reads again (no new prompt) and opens.
    @Test
    fun aReadFailureIsUnavailableAndTryAgainOpensOnceTheStoreReads() = runTest {
        val store = dev.sid.klefki.testing.FakeSecureStore().apply { readError = Exception("Keystore indisponível") }
        val s = setup(FakePlatform(secureStore = store))
        s.lock.unlock()
        runCurrent()
        assertEquals(LockUi.Unavailable, s.lock.ui.value)
        assertEquals(listOf(Route.Lock), s.app.stack.value)

        s.lock.retry()
        runCurrent()
        assertEquals(LockUi.Unavailable, s.lock.ui.value)

        store.readError = null
        s.lock.retry()
        runCurrent()
        assertEquals(listOf(Route.Codes), s.app.stack.value)
        assertEquals(1, s.platform.biometric.prompts.size)
        assertEquals(0, store.writes)
    }

    @Test
    fun tryAgainFromCorruptReadsAgain() = runTest {
        val store = dev.sid.klefki.testing.FakeSecureStore("isto não é json".encodeToByteArray())
        val s = setup(FakePlatform(secureStore = store))
        s.lock.unlock()
        runCurrent()
        assertEquals(LockUi.Corrupt, s.lock.ui.value)
        store.bytes = null
        s.lock.retry()
        runCurrent()
        assertEquals(listOf(Route.Codes), s.app.stack.value)
    }

    @Test
    fun unlockWhileAPromptIsOpenDoesNotPromptTwice() = runTest {
        val s = setup()
        s.lock.unlock()
        s.lock.unlock()
        runCurrent()
        assertEquals(1, s.platform.biometric.prompts.size)
    }

    @Test
    fun autoPromptRunsOnceAndNotAgainAfterCancel() = runTest {
        val s = setup(FakePlatform(biometric = dev.sid.klefki.testing.FakeBiometric(AuthResult.Canceled)))
        s.lock.autoPrompt()
        runCurrent()
        s.lock.autoPrompt()
        runCurrent()
        assertEquals(1, s.platform.biometric.prompts.size)
    }

    @Test
    fun goingToBackgroundLocksAndClearsSensitiveUiState() = runTest {
        val s = setup()
        s.lock.unlock()
        runCurrent()
        s.app.push(Route.Settings)
        s.app.codes.openSearch()
        s.app.codes.query.value = "git"
        assertEquals(listOf(Route.Codes, Route.Settings), s.app.stack.value)

        s.hideFor(30.seconds)
        runCurrent()

        assertEquals(listOf(Route.Lock), s.app.stack.value)
        assertEquals("", s.app.codes.query.value)
        assertEquals(false, s.app.codes.searching.value)
    }

    @Test
    fun hiddenForLessThanThirtySecondsStaysOnTheCodes() = runTest {
        val s = setup()
        s.lock.unlock()
        runCurrent()
        s.app.push(Route.Settings)
        s.app.codes.query.value = "git"

        s.hideFor(29.seconds)
        runCurrent()

        assertEquals(listOf(Route.Codes, Route.Settings), s.app.stack.value)
        assertEquals("git", s.app.codes.query.value)
    }

    @Test
    fun lockHappensTheMomentTheAppBecomesVisibleSoCodesNeverFlash() = runTest {
        val s = setup()
        s.lock.unlock()
        runCurrent()
        s.visible.value = false
        s.time += 45.seconds
        // Sem runCurrent: o bloqueio tem de ser síncrono com o onStart, antes de qualquer quadro.
        s.visible.value = true
        assertEquals(listOf(Route.Lock), s.app.stack.value)
    }

    @Test
    fun theLockDelayFollowsTheMonotonicClockNotTheWallClock() = runTest {
        val s = setup()
        s.lock.unlock()
        runCurrent()
        s.visible.value = false
        s.now += 3_600 // alguém muda a hora do sistema
        s.visible.value = true
        runCurrent()
        assertEquals(Route.Codes, s.app.route.value)

        s.visible.value = false
        s.time += 30.seconds
        s.visible.value = true
        runCurrent()
        assertEquals(Route.Lock, s.app.route.value)
    }

    @Test
    fun anAuthPromptInFlightSurvivesTheDevicePinScreenOnOlderAndroid() = runTest {
        val s = setup()
        s.platform.biometric.hold = true
        s.lock.unlock()
        runCurrent()
        assertTrue(s.lock.prompting)

        // API 26-29: o PIN é outra Activity, então o app sai de vista e volta com o prompt ainda aberto.
        s.hideFor(45.seconds)
        s.lock.autoPrompt()
        runCurrent()
        assertEquals(1, s.platform.biometric.prompts.size)
        assertTrue(s.lock.prompting)
        assertEquals(Route.Lock, s.app.route.value)

        s.platform.biometric.complete(AuthResult.Success)
        runCurrent()
        assertEquals(listOf(Route.Codes), s.app.stack.value)
    }

    @Test
    fun noCredentialIsCheckedAgainWhenTheAppComesBack() = runTest {
        val s = setup(FakePlatform(biometric = dev.sid.klefki.testing.FakeBiometric(AuthResult.NoDeviceCredential)))
        s.lock.autoPrompt()
        runCurrent()
        assertEquals(LockUi.NoCredential, s.lock.ui.value)

        // O usuário definiu um bloqueio de tela nos ajustes e voltou.
        s.platform.biometric.result = AuthResult.Success
        s.hideFor(5.seconds)
        s.lock.autoPrompt()
        runCurrent()

        assertEquals(2, s.platform.biometric.prompts.size)
        assertEquals(listOf(Route.Codes), s.app.stack.value)
    }

    @Test
    fun continueWithoutLockOnlyWorksFromTheNoCredentialState() = runTest {
        val s = setup(FakePlatform(biometric = dev.sid.klefki.testing.FakeBiometric(AuthResult.Canceled)))
        s.lock.autoPrompt()
        runCurrent()
        s.lock.continueWithoutLock()
        runCurrent()
        assertEquals(Route.Lock, s.app.route.value)
    }

    @Test
    fun aPendingClipboardClearSurvivesTheLock() = runTest {
        val s = setup()
        s.lock.unlock()
        runCurrent()
        s.app.repo.add(ParsedAccount("X", "y", TotpParams(Base32.decode("JBSWY3DPEHPK3PXP"))))
        runCurrent()
        s.now = 45
        s.app.codes.copy(s.app.repo.vault.value.accounts.single().id)
        val code = s.platform.clipboard.copied.single()

        s.focused.value = false
        s.visible.value = false
        advanceTimeBy(31_000)
        s.now += 31
        s.time += 31.seconds
        s.visible.value = true
        runCurrent()
        assertEquals(Route.Lock, s.app.route.value)
        assertTrue(s.platform.clipboard.cleared.isEmpty())

        s.focused.value = true
        runCurrent()
        assertEquals(listOf(code), s.platform.clipboard.cleared)
    }

    @Test
    fun comingBackAfterBackgroundPromptsAgainAndLockUiIsReset() = runTest {
        val s = setup(FakePlatform(biometric = dev.sid.klefki.testing.FakeBiometric(AuthResult.Canceled)))
        s.lock.autoPrompt()
        runCurrent()
        assertEquals(LockUi.Canceled, s.lock.ui.value)

        s.hideFor(30.seconds)
        runCurrent()
        assertEquals(LockUi.Prompting, s.lock.ui.value)
        s.lock.autoPrompt()
        runCurrent()
        assertEquals(2, s.platform.biometric.prompts.size)
        assertTrue(s.app.route.value == Route.Lock)
    }

    private suspend fun TestScope.unlockedWith(settings: VaultSettings, platform: FakePlatform = FakePlatform()): Setup {
        val seed = VaultRepository(platform.secureStore) { 0L }
        seed.load()
        seed.updateSettings { settings }
        val s = setup(platform)
        s.lock.unlock()
        runCurrent()
        return s
    }

    @Test
    fun lockAfterImmediatelyLocksOnTheNextReturn() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 0))
        assertEquals(Route.Codes, s.app.route.value)
        s.hideFor(1.seconds)
        assertEquals(Route.Lock, s.app.route.value)
    }

    @Test
    fun lockAfterFiveMinutesKeepsTheCodesOpenUntilThen() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 300))
        s.hideFor(299.seconds)
        assertEquals(Route.Codes, s.app.route.value)
        s.hideFor(300.seconds)
        assertEquals(Route.Lock, s.app.route.value)
    }

    @Test
    fun unlockAppliesTheStoredScreenshotSettingOnce() = runTest {
        val s = unlockedWith(VaultSettings(blockScreenshots = false))
        assertFalse(s.platform.screenSecurity.blocked)
    }

    @Test
    fun lockAfterImmediatelyLocksEvenWithZeroSecondsAway() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 0))
        s.hideFor(Duration.ZERO)
        assertEquals(Route.Lock, s.app.route.value)
    }

    @Test
    fun aPromptInFlightSurvivesHideAndShowEvenAtLockAfterImmediately() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 0))
        s.hideFor(1.seconds)
        s.platform.biometric.hold = true
        s.lock.unlock()
        runCurrent()
        assertTrue(s.lock.prompting)

        s.hideFor(1.seconds)
        runCurrent()
        assertTrue(s.lock.prompting)
        assertEquals(2, s.platform.biometric.prompts.size)

        s.platform.biometric.complete(AuthResult.Success)
        runCurrent()
        assertEquals(Route.Codes, s.app.route.value)
    }

    @Test
    fun anExternalFlowKeepsTheAppUnlockedEvenAtLockAfterImmediately() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 0))

        val result = s.app.external {
            s.hideFor(1.seconds)
            assertEquals(Route.Codes, s.app.route.value)
            "arquivo"
        }

        assertEquals("arquivo", result)
        s.hideFor(1.seconds)
        assertEquals(Route.Lock, s.app.route.value)
    }

    @Test
    fun anExternalFlowThatThrowsStillReleasesTheGuard() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 0))

        assertFailsWith<IllegalStateException> { s.app.external { error("seletor falhou") } }

        s.hideFor(1.seconds)
        assertEquals(Route.Lock, s.app.route.value)
    }

    @Test
    fun nestedExternalFlowsHoldTheGuardUntilTheOutermostEnds() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 0))

        s.app.external {
            s.app.external { }
            s.hideFor(1.seconds)
            assertEquals(Route.Codes, s.app.route.value)
        }
    }

    @Test
    fun anExternalFlowHoldsTheLockForLessThanFiveMinutesAway() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 0))
        s.app.external {
            s.hideFor(4.minutes + 59.seconds)
            assertEquals(Route.Codes, s.app.route.value)
        }
    }

    @Test
    fun anExternalFlowDoesNotHoldTheLockForFiveMinutesAway() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 0))
        s.app.external {
            s.hideFor(5.minutes)
            assertEquals(Route.Lock, s.app.route.value)
        }
    }

    @Test
    fun anExternalFlowNeverHoldsALongerLockDelayPastItsOwnLimit() = runTest {
        val s = unlockedWith(VaultSettings(lockAfterSeconds = 30))
        s.app.external {
            s.hideFor(10.minutes)
            assertEquals(Route.Lock, s.app.route.value)
        }
    }
}
