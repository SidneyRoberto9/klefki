package dev.sid.klefki.ui.screens.settings

import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.vault.VaultRepository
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
        return repo to SettingsState(repo, platform)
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
    fun clockOffsetIsNullWhenTheNetworkTimeIsUnavailable() = runTest {
        val platform = FakePlatform()
        val (_, state) = loaded(platform)
        state.refreshClock()
        assertNull(state.clockOffset.value)

        platform.networkTime.offset = 3
        state.refreshClock()
        assertEquals(3L, state.clockOffset.value)
    }

    @Test
    fun clockWarnsFromFifteenSecondsAndSaysWhichWay() {
        val ok = clockRow(-1)
        assertFalse(ok.warn)
        assertEquals("ok · ±1 s", ok.value)

        assertFalse(clockRow(14).warn)

        val behind = clockRow(20)
        assertTrue(behind.warn)
        assertEquals("-20 s", behind.value)
        assertEquals("Relógio do aparelho atrasado", behind.supporting)

        val ahead = clockRow(-47)
        assertTrue(ahead.warn)
        assertEquals("+47 s", ahead.value)
        assertEquals("Relógio do aparelho adiantado", ahead.supporting)
    }

    @Test
    fun durationsReadAsInTheFrames() {
        assertEquals(listOf("Imediatamente", "30 s", "1 min", "5 min"), listOf(0, 30, 60, 300).map(::durationLabel))
    }
}
