package dev.sid.klefki.ui.components

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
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
        onNode(hasSetTextAction()).assertTextEquals("Nome", "novo texto")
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
        onNode(hasSetTextAction()).assertTextEquals("Nome", "AB")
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
        onNode(hasSetTextAction()).assertTextEquals("Nome", "fixo")
        assertEquals("fixo", value)
    }
}

class TextFieldKeyboardTest {
    @Test
    fun pastedLinksAreNeverAutocorrectedCapitalisedOrLearnedByTheKeyboard() {
        val k = TextFieldVariant.Links.defaultKeyboard()
        assertEquals(KeyboardType.Password, k.keyboardType)
        assertEquals(KeyboardCapitalization.None, k.capitalization)
        assertEquals(false, k.autoCorrectEnabled)
        assertEquals(ImeAction.Default, k.imeAction)
    }

    @Test
    fun secretAndPasswordKeepTheSameProtectionWithADoneKey() {
        for (v in listOf(TextFieldVariant.Secret, TextFieldVariant.Password)) {
            val k = v.defaultKeyboard()
            assertEquals(KeyboardType.Password, k.keyboardType)
            assertEquals(false, k.autoCorrectEnabled)
            assertEquals(ImeAction.Done, k.imeAction)
        }
    }

    @Test
    fun plainTextKeepsTheDefaultKeyboardWithAnExplicitActionKey() {
        assertEquals(KeyboardOptions(imeAction = ImeAction.Done), TextFieldVariant.Text.defaultKeyboard())
        assertEquals(KeyboardOptions(imeAction = ImeAction.Next), TextFieldVariant.Text.defaultKeyboard(ImeAction.Next))
        assertEquals(ImeAction.Next, TextFieldVariant.Password.defaultKeyboard(ImeAction.Next).imeAction)
        assertEquals(ImeAction.Default, TextFieldVariant.Links.defaultKeyboard(ImeAction.Next).imeAction)
    }
}
