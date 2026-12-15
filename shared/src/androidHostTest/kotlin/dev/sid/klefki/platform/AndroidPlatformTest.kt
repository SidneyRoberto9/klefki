package dev.sid.klefki.platform

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AndroidPlatformTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    @Test
    fun copySensitiveMarksTheClipAsSensitive() {
        AndroidClipboard(context).copySensitive("123456")

        val clip = manager.primaryClip!!
        assertEquals("123456", clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
    }

    @Test
    fun clearIfStillClearsOnlyTheCopiedText() {
        val clipboard = AndroidClipboard(context)

        clipboard.copySensitive("123")
        clipboard.clearIfStill("123")
        assertTrue(manager.primaryClip == null || manager.primaryClip!!.itemCount == 0 || manager.primaryClip!!.getItemAt(0).text.isNullOrEmpty())

        clipboard.copySensitive("123")
        manager.setPrimaryClip(ClipData.newPlainText("", "outra coisa"))
        clipboard.clearIfStill("123")
        assertEquals("outra coisa", manager.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test
    @Config(sdk = [32])
    fun networkTimeIsNullBelowAndroid13() {
        assertNull(AndroidNetworkTime().offsetSeconds())
    }

    @Test
    fun blockScreenshotsTogglesFlagSecure() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val security = AndroidScreenSecurity(activity)

        security.setBlockScreenshots(true)
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)

        security.setBlockScreenshots(false)
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Test
    fun cameraIsDeniedForeverOnlyAfterAskingWithoutRationale() {
        assertEquals(CameraStatus.Granted, resolveCameraStatus(granted = true, askedBefore = true, showRationale = false))
        assertEquals(CameraStatus.Denied, resolveCameraStatus(granted = false, askedBefore = false, showRationale = false))
        assertEquals(CameraStatus.Denied, resolveCameraStatus(granted = false, askedBefore = true, showRationale = true))
        assertEquals(CameraStatus.DeniedForever, resolveCameraStatus(granted = false, askedBefore = true, showRationale = false))
    }
}
