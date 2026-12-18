package dev.sid.klefki.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import java.util.TimeZone

class AndroidClockSettings(private val context: Context) : ClockSettings {
    override fun openDateSettings() {
        try {
            context.startActivity(Intent(Settings.ACTION_DATE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            // No settings app to open; nothing else to do.
        }
    }

    override fun utcOffsetSeconds(epochSeconds: Long): Int = TimeZone.getDefault().getOffset(epochSeconds * 1000) / 1000

    override fun autoTimeEnabled(): Boolean? =
        when (Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, -1)) {
            0 -> false
            1 -> true
            else -> null
        }
}
