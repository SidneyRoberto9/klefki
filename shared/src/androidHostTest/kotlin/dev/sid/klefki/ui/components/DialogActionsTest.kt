package dev.sid.klefki.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.ui.capture
import dev.sid.klefki.ui.theme.KlefkiColors
import dev.sid.klefki.ui.theme.KlefkiTheme
import dev.sid.klefki.ui.theme.LocalReduceMotion
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DialogActionsTest {
    private fun androidx.compose.ui.test.ComposeUiTest.show() = setContent {
        CompositionLocalProvider(LocalReduceMotion provides true) {
            KlefkiTheme {
                Box(Modifier.fillMaxSize().background(KlefkiColors.ground)) {
                    Dialog(
                        "GitHub · sidneyroberto9 já está salva",
                        onDismiss = {},
                        actions = {
                            Button("Manter as duas", {}, tone = ButtonTone.Ghost)
                            Button("Substituir", {}, tone = ButtonTone.Danger)
                        },
                    ) { BasicText("Substituir troca o segredo da conta salva.") }
                }
            }
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.panel(): DpRect =
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).getBoundsInRoot()

    private fun androidx.compose.ui.test.ComposeUiTest.assertBothActionsInsideThePanel() {
        val panel = panel()
        listOf("Manter as duas", "Substituir").forEach {
            val b = onNodeWithText(it).getBoundsInRoot()
            assertTrue(b.left >= panel.left && b.right <= panel.right, "$it fora do diálogo: $b em $panel")
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
    fun bothActionsShareOneLineWhenTheyFit() = runComposeUiTest {
        show()
        assertEquals(onNodeWithText("Manter as duas").getBoundsInRoot().top, onNodeWithText("Substituir").getBoundsInRoot().top)
        assertBothActionsInsideThePanel()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun actionsStackRightAlignedInsideTheDialogOnANarrowScreen() = runComposeUiTest {
        show()
        val keep = onNodeWithText("Manter as duas").getBoundsInRoot()
        val replace = onNodeWithText("Substituir").getBoundsInRoot()
        assertTrue(keep.bottom <= replace.top || replace.bottom <= keep.top, "devia empilhar: $keep $replace")
        assertEquals(keep.right.value, replace.right.value, 0.5f)
        assertBothActionsInsideThePanel()
        capture("dialog-actions-320")
    }
}
