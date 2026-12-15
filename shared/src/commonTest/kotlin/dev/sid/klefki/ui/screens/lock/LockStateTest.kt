package dev.sid.klefki.ui.screens.lock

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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LockStateTest {
    private class Setup(val scope: TestScope, val platform: FakePlatform = FakePlatform(), val visible: MutableStateFlow<Boolean> = MutableStateFlow(true)) {
        val app = AppState(platform, { 0L }, scope.backgroundScope, visible = visible)
        val lock get() = app.lock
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

        s.visible.value = false
        runCurrent()

        assertEquals(listOf(Route.Lock), s.app.stack.value)
        assertEquals("", s.app.codes.query.value)
        assertEquals(false, s.app.codes.searching.value)
    }

    @Test
    fun comingBackAfterBackgroundPromptsAgainAndLockUiIsReset() = runTest {
        val s = setup(FakePlatform(biometric = dev.sid.klefki.testing.FakeBiometric(AuthResult.Canceled)))
        s.lock.autoPrompt()
        runCurrent()
        assertEquals(LockUi.Canceled, s.lock.ui.value)

        s.visible.value = false
        runCurrent()
        assertEquals(LockUi.Prompting, s.lock.ui.value)
        s.visible.value = true
        s.lock.autoPrompt()
        runCurrent()
        assertEquals(2, s.platform.biometric.prompts.size)
        assertTrue(s.app.route.value == Route.Lock)
    }
}
