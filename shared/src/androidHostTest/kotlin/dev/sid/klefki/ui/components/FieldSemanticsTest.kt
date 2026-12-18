package dev.sid.klefki.ui.components

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.ui.theme.KlefkiTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// A11Y-001: o rótulo fica na semântica do próprio campo; contentDescription no nó editável esconderia o valor no TalkBack.
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class FieldSemanticsTest {
    @Test
    fun textFieldExposesLabelValueAndErrorOnOneNodeWithoutContentDescription() = runComposeUiTest {
        setContent {
            KlefkiTheme { TextField("abc", {}, "Nome", state = TextFieldState.Error, helper = "Nome inválido") }
        }
        val config = onNode(hasSetTextAction()).fetchSemanticsNode().config
        assertEquals("abc", config.getOrNull(SemanticsProperties.EditableText)?.text)
        assertTrue(config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Nome" })
        assertEquals("Nome inválido", config.getOrNull(SemanticsProperties.Error))
        assertNull(config.getOrNull(SemanticsProperties.ContentDescription))
    }

    @Test
    fun searchFieldExposesItsLabelAndValueWithoutContentDescription() = runComposeUiTest {
        setContent { KlefkiTheme { SearchField("git", {}) } }
        val config = onNode(hasSetTextAction()).fetchSemanticsNode().config
        assertEquals("git", config.getOrNull(SemanticsProperties.EditableText)?.text)
        assertTrue(config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Buscar conta" })
        assertNull(config.getOrNull(SemanticsProperties.ContentDescription))
    }
}
