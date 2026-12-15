package dev.sid.klefki.platform

import android.app.Activity
import android.view.WindowManager

class AndroidScreenSecurity(private val activity: Activity) : ScreenSecurity {
    override fun setBlockScreenshots(on: Boolean) {
        if (on) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
