package dev.sid.klefki.platform

import android.app.Activity
import android.view.WindowManager

/** FLAG_SECURE starts ON (the default of `VaultSettings.blockScreenshots`); settings clear it when the user opts out. */
class AndroidScreenSecurity(private val activity: Activity) : ScreenSecurity {
    init {
        setBlockScreenshots(true)
    }

    override fun setBlockScreenshots(on: Boolean) {
        if (on) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
