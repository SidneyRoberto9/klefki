package dev.sid.klefki.platform

import android.os.Build
import android.os.SystemClock
import java.time.DateTimeException
import kotlin.math.roundToLong

class AndroidNetworkTime : NetworkTime {
    override fun offsetSeconds(): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val network = try {
            SystemClock.currentNetworkTimeClock().millis()
        } catch (e: DateTimeException) {
            return null
        }
        return ((network - System.currentTimeMillis()) / 1000.0).roundToLong()
    }
}
