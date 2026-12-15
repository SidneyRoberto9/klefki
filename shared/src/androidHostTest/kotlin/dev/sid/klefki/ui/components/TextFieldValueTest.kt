package dev.sid.klefki.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sid.klefki.ui.theme.KlefkiTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class TextFieldValueTest {
    @Test
    fun prefilledValueStartsWithTheCursorAtTheEnd() = runComposeUiTest {
        var value by mutableStateOf("Google")
        setContent { KlefkiTheme { TextField(value, { value = it }, "Nome") } }
        onNode(hasSetTextAction()).performTextInput(" pessoal")
        assertEquals("Google pessoal", value)
    }

    @Test
    fun externalValueUpdateReplacesTheText() = runComposeUiTest {
        var value by mutableStateOf("a")
        setContent { KlefkiTheme { TextField(value, { value = it }, "Nome") } }
        value = "novo texto"
        waitForIdle()
        onNode(hasSetTextAction()).assertTextEquals("novo texto")
        onNode(hasSetTextAction()).performTextInput("!")
        assertEquals("novo texto!", value)
    }

    @Test
    fun parentThatRewritesTheValueShowsTheRewriteWithoutLooping() = runComposeUiTest {
        var value by mutableStateOf("")
        var calls = 0
        setContent { KlefkiTheme { TextField(value, { calls++; value = it.uppercase() }, "Nome") } }
        onNode(hasSetTextAction()).performTextInput("ab")
        assertEquals("AB", value)
        onNode(hasSetTextAction()).assertTextEquals("AB")
        assertEquals(true, calls < 5)
    }

    @Test
    fun typingThenDeletingBeforeRecompositionStillReportsTheDelete() {
        val typed = editField(TextFieldValue(""), TextFieldValue("a"), secret = false)
        assertEquals("a", typed.emit)
        // O pai ainda enxerga "" (recomposição pendente), mas o campo já mostra "a": apagar tem de avisar "".
        val deleted = editField(typed.field, TextFieldValue(""), secret = false)
        assertEquals("", deleted.emit)
        assertEquals(null, editField(deleted.field, TextFieldValue("", TextRange(0)), secret = false).emit)
    }

    @Test
    fun secretEditDropsNewlinesAndOnlyReportsRealChanges() {
        val edit = editField(TextFieldValue("JBSW"), TextFieldValue("JBSW\n"), secret = true)
        assertEquals("JBSW", edit.field.text)
        assertEquals(null, edit.emit)
    }

    @Test
    fun parentThatIgnoresChangesKeepsTheOldTextOnScreen() = runComposeUiTest {
        var value by mutableStateOf("fixo")
        setContent { KlefkiTheme { TextField(value, { }, "Nome") } }
        onNode(hasSetTextAction()).performTextInput("x")
        waitForIdle()
        onNode(hasSetTextAction()).assertTextEquals("fixo")
        assertEquals("fixo", value)
    }
}
