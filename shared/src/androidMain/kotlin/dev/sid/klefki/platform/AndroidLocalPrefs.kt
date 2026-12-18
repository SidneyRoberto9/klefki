package dev.sid.klefki.platform

import android.content.Context

class AndroidLocalPrefs(context: Context) : LocalPrefs {
    private val prefs = context.getSharedPreferences("klefki_local", Context.MODE_PRIVATE)

    override fun getLong(key: String): Long? = if (prefs.contains(key)) prefs.getLong(key, 0L) else null

    override fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }
}
