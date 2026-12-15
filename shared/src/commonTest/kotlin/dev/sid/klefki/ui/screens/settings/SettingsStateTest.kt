package dev.sid.klefki.ui.screens.settings

import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.vault.VaultRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsStateTest {
    private suspend fun loaded(platform: FakePlatform = FakePlatform()): Pair<VaultRepository, SettingsState> {
        val repo = VaultRepository(platform.secureStore) { 0L }
        repo.load()
        return repo to SettingsState(repo, platform) { 52_367L }
    }

    private suspend fun FakePlatform.reloaded() = VaultRepository(secureStore) { 0L }.also { it.load() }.vault.value.settings

    @Test
    fun turningOffBlockScreenshotsAppliesItAtOnceAndPersists() = runTest {
        val platform = FakePlatform()
        val (_, state) = loaded(platform)
        assertTrue(platform.screenSecurity.blocked)

        assertTrue(state.setBlockScreenshots(false))

        assertFalse(platform.screenSecurity.blocked)
        assertFalse(platform.reloaded().blockScreenshots)
    }

    @Test
    fun aFailedWriteLeavesTheFlagAlone() = runTest {
        val platform = FakePlatform()
        val (repo, state) = loaded(platform)
        platform.secureStore.failWrites = true

        assertFalse(state.setBlockScreenshots(false))

        assertTrue(platform.screenSecurity.blocked)
        assertTrue(repo.vault.value.settings.blockScreenshots)
    }

    @Test
    fun clipboardClearAndLockAfterPersist() = runTest {
        val platform = FakePlatform()
        val (_, state) = loaded(platform)

        assertTrue(state.setClipboardClearSeconds(60))
        assertTrue(state.setLockAfterSeconds(300))

        val saved = platform.reloaded()
        assertEquals(60, saved.clipboardClearSeconds)
        assertEquals(300, saved.lockAfterSeconds)
    }

    @Test
    fun clockReadingIsNullWhenTheNetworkTimeIsUnavailable() = runTest {
        val platform = FakePlatform()
        val (_, state) = loaded(platform)
        state.refreshClock()
        assertNull(state.clockReading.value)

        platform.networkTime.offset = 3
        state.refreshClock()
        assertEquals(ClockReading(offset = 3, deviceEpochSeconds = 52_367L), state.clockReading.value)
    }

    @Test
    fun aPlatformFailureReadingTheClockLeavesNoReadingInsteadOfCrashing() = runTest {
        val platform = FakePlatform()
        val (_, state) = loaded(platform)
        platform.networkTime.offset = 3
        state.refreshClock()
        platform.networkTime.error = IllegalStateException("sem rede")

        state.refreshClock()

        assertNull(state.clockReading.value)
    }

    @Test
    fun clockWarnsFromFifteenSecondsAndSaysWhichWay() {
        val ok = clockRow(-1)
        assertFalse(ok.warn)
        assertEquals("ok · ±1 s", ok.value)
        assertEquals("Comparado à hora de rede", ok.supporting)

        assertFalse(clockRow(14).warn)
        assertFalse(clockRow(-14).warn)
        assertTrue(clockRow(15).warn)
        assertTrue(clockRow(-15).warn)

        val behind = clockRow(20)
        assertEquals("-20 s", behind.value)
        assertEquals("relógio do aparelho atrasado", behind.caption)

        val ahead = clockRow(-47)
        assertEquals("+47 s", ahead.value)
        assertEquals("relógio do aparelho adiantado", ahead.caption)
        assertEquals("Comparado à hora de rede", ahead.supporting)
    }

    @Test
    fun timeOfDayFollowsTheLocalOffsetAndWrapsAroundMidnight() {
        assertEquals("14:32:47", timeOfDay(52_367, 0))
        assertEquals("11:32:47", timeOfDay(52_367, -3 * 3_600))
        assertEquals("23:00:10", timeOfDay(10, -3_600))
        assertEquals("00:00:05", timeOfDay(86_400 + 5, 0))
    }

    @Test
    fun anEmptyVersionNameShowsAQuestionMark() = runTest {
        assertEquals("?", loaded(FakePlatform(appVersion = "")).second.appVersion)
        assertEquals("1.0.0", loaded().second.appVersion)
    }

    @Test
    fun concurrentChangesToDifferentSettingsDoNotDropEachOther() = runTest {
        val platform = FakePlatform()
        val (_, state) = loaded(platform)
        val gate = CompletableDeferred<Unit>()
        platform.secureStore.gate = gate

        val a = launch { state.setLockAfterSeconds(300) }
        val b = launch { state.setClipboardClearSeconds(60) }
        runCurrent()
        gate.complete(Unit)
        a.join()
        b.join()

        val saved = platform.reloaded()
        assertEquals(300, saved.lockAfterSeconds)
        assertEquals(60, saved.clipboardClearSeconds)
    }

    @Test
    fun durationsReadAsInTheFrames() {
        assertEquals(listOf("Imediatamente", "30 s", "1 min", "5 min"), listOf(0, 30, 60, 300).map(::durationLabel))
    }
}
