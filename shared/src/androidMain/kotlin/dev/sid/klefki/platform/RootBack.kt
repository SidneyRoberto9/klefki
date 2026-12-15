package dev.sid.klefki.platform

import androidx.activity.ComponentActivity
import androidx.activity.addCallback

/**
 * Back at the root of the app sends the task to the background instead of finishing the Activity. On API 26-30
 * finishing would cancel the composition and with it the pending clipboard clear; API 31+ already does this.
 * Call it before `setContent`: back handlers Compose registers later take priority.
 */
fun ComponentActivity.moveTaskToBackOnRootBack() {
    onBackPressedDispatcher.addCallback(this) { moveTaskToBack(true) }
}
