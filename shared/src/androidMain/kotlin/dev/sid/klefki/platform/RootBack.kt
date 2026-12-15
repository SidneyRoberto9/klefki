package dev.sid.klefki.platform

import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import android.os.Build

/**
 * Back at the root of the app sends the task to the background instead of finishing the Activity. On API 26-30
 * finishing would cancel the composition and with it the pending clipboard clear. From API 31 the system already
 * sends the task to the background on back at the root, so nothing is registered there.
 * Call it before `setContent`: back handlers Compose registers later take priority.
 */
fun ComponentActivity.moveTaskToBackOnRootBack() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
    onBackPressedDispatcher.addCallback(this) { moveTaskToBack(true) }
}
