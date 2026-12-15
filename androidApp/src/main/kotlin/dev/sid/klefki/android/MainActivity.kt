package dev.sid.klefki.android

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import dev.sid.klefki.App
import dev.sid.klefki.platform.AndroidPlatform

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val platform = AndroidPlatform(this)
        setContent { App(platform) }
    }
}
