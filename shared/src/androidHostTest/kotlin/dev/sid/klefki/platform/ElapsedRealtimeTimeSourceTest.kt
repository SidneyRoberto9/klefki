package dev.sid.klefki.platform

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ElapsedRealtimeTimeSourceTest {
    @Test
    fun followsSystemClockElapsedRealtimeSoDeviceSleepIsCounted() {
        val mark = ElapsedRealtimeTimeSource.markNow()
        assertTrue(mark.elapsedNow() < 1.seconds)

        // advanceBy move o elapsedRealtime (o relógio que também conta o aparelho em suspensão).
        ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(10))

        assertEquals(10 * 60, mark.elapsedNow().inWholeSeconds.toInt())
    }
}
