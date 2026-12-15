package dev.sid.klefki.platform

import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.testing.FakePlatform
import dev.sid.klefki.AppRoutes
import dev.sid.klefki.ui.AppState
import dev.sid.klefki.ui.Route
import dev.sid.klefki.ui.theme.KlefkiTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackTestActivity : FragmentActivity() {
    var movedToBack = 0

    override fun moveTaskToBack(nonRoot: Boolean): Boolean {
        movedToBack++
        return true
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], qualifiers = "w390dp-h844dp-xhdpi")
class RootBackTest {
    private fun launch(): Pair<BackTestActivity, AppState> {
        val controller = Robolectric.buildActivity(BackTestActivity::class.java).create()
        val activity = controller.get()
        val app = AppState(FakePlatform(), { 0L }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), start = Route.Codes)
        // Same order as MainActivity: the root fallback first, so Compose's BackHandler registered later wins.
        activity.moveTaskToBackOnRootBack()
        activity.setContent { KlefkiTheme { AppRoutes(app) } }
        controller.start().postCreate(null).resume().visible()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        return activity to app
    }

    @Test
    fun backAtTheRootMovesTheTaskToBackInsteadOfFinishing() {
        val (activity, _) = launch()
        activity.onBackPressedDispatcher.onBackPressed()
        assertFalse(activity.isFinishing)
        assertEquals(1, activity.movedToBack)
    }

    @Test
    @Config(sdk = [31])
    fun fromApi31TheSystemOwnsBackAtTheRootSoNothingIsRegistered() {
        val activity = Robolectric.buildActivity(BackTestActivity::class.java).create().get()
        activity.moveTaskToBackOnRootBack()
        assertFalse(activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    @Test
    fun backOnADeeperScreenPopsTheStack() {
        val (activity, app) = launch()
        app.push(Route.Settings)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        activity.onBackPressedDispatcher.onBackPressed()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf<Route>(Route.Codes), app.stack.value)
        assertEquals(0, activity.movedToBack)
        assertTrue(!activity.isFinishing)
    }
}
