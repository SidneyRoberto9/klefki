package dev.sid.klefki.ui

import dev.sid.klefki.model.Computer
import dev.sid.klefki.otpauth.ParsedAccount
import dev.sid.klefki.pairing.Messages
import dev.sid.klefki.platform.AuthResult
import dev.sid.klefki.pairing.PairingCrypto
import dev.sid.klefki.pairing.RequestMsg
import dev.sid.klefki.pairing.Slot
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.testing.FakeSecureStore
import dev.sid.klefki.vault.VaultFailure
import dev.sid.klefki.vault.VaultRepository
import dev.sid.klefki.totp.Base32
import dev.sid.klefki.totp.HashAlgorithm
import dev.sid.klefki.totp.TotpParams
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppStateTest {
    @Test
    fun startsLocked() {
        assertEquals(Route.Lock, AppState(FakePlatform(), { 0L }, TestScope()).route.value)
    }

    @Test
    fun navigationIsAStackAndPopFailsAtTheRoot() {
        val app = AppState(FakePlatform(), { 0L }, TestScope(), start = Route.Codes)
        assertEquals(Route.Codes, app.route.value)
        assertFalse(app.pop())

        app.push(Route.AddChoice)
        app.push(Route.EditAccount("a"))
        assertEquals(Route.EditAccount("a"), app.route.value)
        assertTrue(app.pop())
        assertEquals(Route.AddChoice, app.route.value)
        assertTrue(app.pop())
        assertFalse(app.pop())
        assertEquals(Route.Codes, app.route.value)
    }

    @Test
    fun pushingTheRouteAlreadyOnTopIsIgnored() {
        val app = AppState(FakePlatform(), { 0L }, TestScope(), start = Route.Codes)
        app.push(Route.Settings)
        app.push(Route.Settings)
        assertEquals(2, app.stack.value.size)
        assertTrue(app.pop())
        assertEquals(Route.Codes, app.route.value)
        assertFalse(app.pop())
    }

    @Test
    fun aLateNavigationAfterLockingCannotBypassTheLockScreen() {
        val app = AppState(FakePlatform(), { 0L }, TestScope(), start = Route.Codes)
        app.push(Route.Settings)
        app.lockNow()

        app.push(Route.AddChoice)
        app.replace(Route.Codes)
        app.push(Route.ShowSecret("a"))
        assertEquals(listOf<Route>(Route.Lock), app.stack.value)
    }

    @Test
    fun theScannerIsRefusedAboveTheLockScreen() {
        val app = AppState(FakePlatform(), { 0L }, TestScope())
        app.push(Route.ScanQr)
        app.replace(Route.ScanQr)
        assertEquals(listOf<Route>(Route.Lock), app.stack.value)
    }

    @Test
    fun theLockScreenStillReachesImportFromACorruptVault() = runTest {
        val app = AppState(FakePlatform(secureStore = FakeSecureStore("isto não é json".encodeToByteArray())), { 0L }, TestScope())
        // Before any load, the lock screen leads nowhere: only an unreadable vault opens Import.
        app.lock.importBackup()
        assertEquals(listOf(Route.Lock), app.stack.value)
        app.repo.load()
        app.lock.importBackup()
        assertEquals(listOf(Route.Lock, Route.Import), app.stack.value)

        app.replace(Route.ScanQr)
        assertEquals(listOf(Route.Lock, Route.ScanQr), app.stack.value)
        app.push(Route.Import)
        assertEquals(listOf(Route.Lock, Route.ScanQr, Route.Import), app.stack.value)
    }

    @Test
    fun comingBackUnlockedBeforeTheLockTimeoutLooksForARequest() = runTest {
        val platform = FakePlatform()
        val key = CryptographyRandom.nextBytes(32)
        val b64u = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val computer = Computer("c1AAAAAAAAAAAAAAAAAAAA", "Notebook · Chrome", "http://relay", b64u.encode(key), 1L)
        val seed = VaultRepository(platform.secureStore) { 0L }
        seed.load()
        seed.addComputer(computer)
        val visible = MutableStateFlow(true)
        val time = TestTimeSource()
        val app = AppState(platform, { 0L }, backgroundScope, visible = visible, timeSource = time)
        app.lock.unlock()
        runCurrent()
        assertEquals(listOf<Route>(Route.Codes), app.stack.value)

        visible.value = false
        val json = Messages.json.encodeToString(RequestMsg.serializer(), RequestMsg("req", "i1", "https://github.com", 0L))
        platform.relay.slots[computer.channel to Slot.REQ] = PairingCrypto.seal(key, computer.channel, Slot.REQ, json)
        time += 5.seconds
        visible.value = true
        runCurrent()

        assertEquals(listOf(Route.Codes, Route.Request), app.stack.value)
    }

    @Test
    fun theNetworkComingBackMakesTheCloudSendWhatItKept() = runTest {
        val platform = FakePlatform()
        val app = AppState(platform, { 1_700_000_000L + testScheduler.currentTime / 1_000 }, backgroundScope)
        app.repo.load()
        app.cloud.activate()
        platform.cloud.failWith = kotlinx.io.IOException("sem rede")
        app.repo.add(ParsedAccount("GitHub", "sid", TotpParams(Base32.decode("JBSWY3DPEHPK3PXP"), HashAlgorithm.SHA1, 6, 30)))
        advanceTimeBy(2_100)
        runCurrent()
        val versions = platform.cloud.vaults.values.single().versions.size

        platform.cloud.failWith = null
        platform.networkAvailable.emit(Unit)
        runCurrent()

        assertEquals(versions + 1, platform.cloud.vaults.values.single().versions.size)
    }

    @Test
    fun aFailedVaultWriteLeavesItsKindInTheDiagnostics() = runTest {
        val platform = FakePlatform()
        val app = AppState(platform, { 5L }, backgroundScope)
        app.repo.load()
        app.repo.add(ParsedAccount("GitHub", "sid", TotpParams(Base32.decode("JBSWY3DPEHPK3PXP"), HashAlgorithm.SHA1, 6, 30)))
        platform.secureStore.failWrites = true

        assertFalse(app.account.setPinned(app.repo.vault.value.accounts.single().id, true))

        assertEquals(listOf("conta" to VaultFailure.Locked), app.diagnostics.recent.value.map { it.where to it.failure })
    }

    @Test
    fun aCloudFailureLeavesItsKindInTheDiagnostics() = runTest {
        val platform = FakePlatform()
        val app = AppState(platform, { 5L }, backgroundScope)
        app.repo.load()
        platform.cloud.failWith = kotlinx.io.IOException("sem rede")

        runCatching { app.cloud.activate() }

        assertEquals(listOf("nuvem" to VaultFailure.Io), app.diagnostics.recent.value.map { it.where to it.failure })
    }

    @Test
    fun aSystemErrorOnConfirmingACloudActionRefusesItAndSaysWhy() = runTest {
        val platform = FakePlatform()
        platform.biometric.result = AuthResult.Error("sensor bloqueado")
        val app = AppState(platform, { 5L }, backgroundScope)

        assertFalse(app.confirmCloudAction("Desativar nuvem", "Confirme."))

        assertEquals(AUTH_FAILED, app.cloudUi.notice.value)
    }

    @Test
    fun regeneratingTheCodeAfterASystemErrorChangesNothing() = runTest {
        val platform = FakePlatform()
        val app = AppState(platform, { 5L }, backgroundScope)
        app.repo.load()
        app.cloud.activate()
        val root = app.repo.vault.value.cloud!!.rootB64
        platform.biometric.result = AuthResult.Error("sensor bloqueado")

        app.cloudActions.regenerate()
        runCurrent()

        assertEquals(root, app.repo.vault.value.cloud!!.rootB64)
        assertEquals(AUTH_FAILED, app.cloudUi.notice.value)
        assertEquals(null, app.cloudActions.failure.value)
        assertFalse(app.cloudActions.regenerating.value)
    }

    @Test
    fun regeneratingTheCodeWhileOfflineReportsTheFailureAndKeepsTheOldCode() = runTest {
        val platform = FakePlatform()
        val app = AppState(platform, { 5L }, backgroundScope)
        app.repo.load()
        app.cloud.activate()
        val root = app.repo.vault.value.cloud!!.rootB64
        platform.cloud.failWith = kotlinx.io.IOException("sem rede")

        app.cloudActions.regenerate()
        runCurrent()

        assertEquals(
            "Não foi possível gerar o código novo. Sem conexão com o servidor. O código antigo continua valendo.",
            app.cloudActions.failure.value,
        )
        assertEquals(root, app.repo.vault.value.cloud!!.rootB64)
        assertFalse(app.cloudActions.regenerating.value)
    }

    @Test
    fun aCodeRegeneratedAfterTheAppLockedDoesNotSkipThePromptOnTheNextReveal() = runTest {
        val platform = FakePlatform()
        val app = AppState(platform, { 5L }, backgroundScope)
        app.repo.load()
        app.cloud.activate()
        platform.biometric.hold = true

        app.cloudActions.regenerate()
        runCurrent()
        app.lockNow()
        platform.biometric.complete(AuthResult.Success)
        runCurrent()

        assertFalse(app.cloudActions.consumeCodeConfirmation())
    }

    @Test
    fun disablingTheCloudRunsInTheAppScopeAndKeepsTheCode() = runTest {
        val app = AppState(FakePlatform(), { 5L }, backgroundScope)
        app.repo.load()
        app.cloud.activate()

        app.cloudActions.disable()
        runCurrent()

        assertFalse(app.repo.vault.value.cloud!!.enabled)
        assertEquals(null, app.cloudActions.failure.value)
    }

    @Test
    fun aFailedCloudActionKeepsItsReasonUntilItIsCleared() = runTest {
        val platform = FakePlatform()
        val app = AppState(platform, { 5L }, backgroundScope)
        app.repo.load()
        app.cloud.activate()
        platform.cloud.failWith = kotlinx.io.IOException("sem rede")

        app.cloudActions.recreate()
        runCurrent()

        assertEquals("Não foi possível criar a nuvem de novo. Sem conexão com o servidor.", app.cloudActions.failure.value)
        assertFalse(app.cloudActions.recreating.value)
        app.lockNow()
        assertEquals(null, app.cloudActions.failure.value)
    }

    @Test
    fun lockingEmptiesTheDerivedCodesEvenWithNoCollectorOnTheList() = runTest {
        val app = unlockedWithAccount(MutableStateFlow(true), TestTimeSource(), collecting = false)
        val collector = launch { app.codes.items.collect {} }
        runCurrent()
        assertTrue(app.codes.items.value.isNotEmpty())
        collector.cancel()
        advanceTimeBy(10_000)
        runCurrent()
        app.lockNow()
        runCurrent()
        assertTrue(app.codes.items.value.isEmpty())
    }

    private suspend fun TestScope.unlockedWithAccount(
        visible: MutableStateFlow<Boolean>,
        time: TestTimeSource,
        collecting: Boolean = true,
    ): AppState {
        val platform = FakePlatform()
        val seed = VaultRepository(platform.secureStore) { 0L }
        seed.load()
        seed.add(dev.sid.klefki.otpauth.ParsedAccount("GitHub", "sid", dev.sid.klefki.totp.TotpParams(ByteArray(20))))
        val app = AppState(platform, { 0L }, backgroundScope, visible = visible, timeSource = time)
        app.lock.unlock()
        runCurrent()
        if (collecting) backgroundScope.launch { app.codes.items.collect {} }
        runCurrent()
        return app
    }

    @Test
    fun lockingEmptiesTheDerivedCodes() = runTest {
        val app = unlockedWithAccount(MutableStateFlow(true), TestTimeSource())
        assertTrue(app.codes.items.value.isNotEmpty())
        app.lockNow()
        runCurrent()
        assertTrue(app.codes.items.value.isEmpty())
    }

    @Test
    fun anExternalFlowHoldsTheLockOnlyUntilItsResultArrives() = runTest {
        val visible = MutableStateFlow(true)
        val time = TestTimeSource()
        val app = unlockedWithAccount(visible, time)
        val result = CompletableDeferred<Unit>()
        backgroundScope.launch { app.external { result.await() } }
        runCurrent()

        visible.value = false
        time += 60.seconds
        visible.value = true
        runCurrent()
        assertEquals(Route.Codes, app.route.value)

        result.complete(Unit)
        runCurrent()
        visible.value = false
        time += 60.seconds
        visible.value = true
        runCurrent()
        assertEquals(Route.Lock, app.route.value)
    }

    @Test
    fun anExternalFlowDoesNotHoldTheLockBeyondTheCeiling() = runTest {
        val visible = MutableStateFlow(true)
        val time = TestTimeSource()
        val app = unlockedWithAccount(visible, time)
        backgroundScope.launch { app.external { CompletableDeferred<Unit>().await() } }
        runCurrent()
        visible.value = false
        time += 5.minutes
        visible.value = true
        runCurrent()
        assertEquals(Route.Lock, app.route.value)
    }
}
