package dev.sid.klefki.platform

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.fragment.app.FragmentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

class NoSettingsActivity : FragmentActivity() {
    var attempts = 0

    override fun startActivity(intent: Intent?) {
        attempts++
        throw ActivityNotFoundException()
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AndroidCameraTest {
    @Test
    fun openingAppSettingsWithNoSettingsAppDoesNotCrash() {
        val activity = Robolectric.buildActivity(NoSettingsActivity::class.java).create().get()
        AndroidCamera(activity).openAppSettings()
        assertEquals(1, activity.attempts)
    }
}
