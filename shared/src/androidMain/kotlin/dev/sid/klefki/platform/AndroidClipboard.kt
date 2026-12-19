package dev.sid.klefki.platform

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

class AndroidClipboard(context: Context) : Clipboard {
    private val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    override var pendingClear: PendingClear?
        get() = pending
        set(value) {
            pending = value
        }

    override fun copySensitive(text: String) {
        val clip = ClipData.newPlainText(LABEL, text)
        clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE_KEY, true) }
        manager.setPrimaryClip(clip)
    }

    override fun clearIfStill(text: String) {
        // Reading another app's clip shows the paste toast on Android 12+, so look at the label first.
        if (manager.primaryClipDescription?.label != LABEL) return
        val current = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (current != text) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.clearPrimaryClip()
        } else {
            manager.setPrimaryClip(ClipData.newPlainText(LABEL, ""))
        }
    }

    private companion object {
        // Process-wide on purpose: the Activity (and this object) can be destroyed while a clear is still due.
        @Volatile
        var pending: PendingClear? = null

        const val LABEL = "klefki-code"

        // ClipDescription.EXTRA_IS_SENSITIVE only exists from API 33; the key is honoured as a plain extra before that.
        val SENSITIVE_KEY: String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE
            else "android.content.extra.IS_SENSITIVE"
    }
}
