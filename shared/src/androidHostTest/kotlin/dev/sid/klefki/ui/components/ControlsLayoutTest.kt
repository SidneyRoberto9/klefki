package dev.sid.klefki.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.ui.theme.KlefkiTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

// UI-001: rótulo longo quebra em até 2 linhas e a altura cresce além dos 48 dp, em vez de cortar.
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class ControlsLayoutTest {
    @Test
    fun longButtonLabelWrapsAndGrowsTaller() = runComposeUiTest {
        val label = "Abrir ajustes de segurança do aparelho"
        setContent { KlefkiTheme { Box(Modifier.width(200.dp)) { Button(label, {}, width = ButtonWidth.Full) } } }
        val node = onNodeWithText(label)
        node.assertHeightIsAtLeast(48.dp)
        assertTrue(node.getUnclippedBoundsInRoot().let { it.bottom - it.top } > 48.dp)
    }

    @Test
    fun segmentedChoiceKeepsEveryLabelAndGrowsTaller() = runComposeUiTest {
        setContent { KlefkiTheme { Box(Modifier.width(240.dp)) { SegmentedChoice("Bloquear", listOf("Imediatamente", "Depois de um minuto", "Nunca"), 0, {}) } } }
        onNodeWithText("Depois de um minuto").assertHeightIsAtLeast(48.dp)
        assertTrue(onNodeWithText("Depois de um minuto").getUnclippedBoundsInRoot().let { it.bottom - it.top } > 48.dp)
    }
}
