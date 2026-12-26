package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.autofill.FillableData
import androidx.compose.ui.autofill.createFromText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The app's field shows what its screen holds and hands every edit straight back, as
 * Foundation's value-based field did: what is typed or autofilled is the screen's before
 * anything else runs, a keyboard action included, and the screen clearing, rewriting or turning
 * down an edit, or restoring a value after the activity was recreated, is what the field shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TextFieldHolderTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var text by mutableStateOf("")
    private var submitted: String? = null

    private fun show(accept: (String) -> String? = { it }) = composeRule.setContent {
        MaterialTheme {
            TigerDuckTextField(
                value = text,
                onValueChange = { typed -> accept(typed)?.let { text = it } },
                label = { Text("Nickname") },
                singleLine = true,
                shape = FieldShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submitted = text }),
            )
        }
    }

    private fun field() = composeRule.onNode(hasSetTextAction())

    private fun holds(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value))

    @Test
    fun `what is typed is the screen's at once`() {
        show()
        field().performTextInput("B113")
        // Read on the main thread before a frame could pass: no recomposition carried it over.
        assertEquals("B113", composeRule.runOnUiThread { text })
    }

    @Test
    fun `typing starts before the text a field opens with, or after it for a name being edited`() {
        var atEnd by mutableStateOf(false)
        composeRule.setContent {
            MaterialTheme { key(atEnd) { TigerDuckTextField(text, { text = it }, cursorAtEnd = atEnd) } }
        }
        composeRule.runOnIdle { atEnd = true; text = "BeeNick" }
        field().performTextInput("X")
        assertEquals("BeeNickX", composeRule.runOnIdle { text })

        composeRule.runOnIdle { atEnd = false }
        field().performTextInput("X")
        assertEquals("XBeeNickX", composeRule.runOnIdle { text })
    }

    @Test
    fun `the keyboard's action reads what was just typed`() {
        show()
        field().performTextInput("B11300001")
        field().performImeAction()
        assertEquals("B11300001", submitted)
    }

    @Test
    fun `the screen clearing the field empties it`() {
        show()
        field().performTextInput("B113")
        composeRule.runOnIdle { text = "" }
        field().assert(holds(""))
        field().performTextInput("C")
        composeRule.runOnIdle { assertEquals("C", text) }
    }

    @Test
    fun `a screen that rewrites what is typed is followed`() {
        show { it.uppercase() }
        field().performTextInput("b1")
        field().assert(holds("B1"))
        field().performTextInput("a")
        field().assert(holds("B1A"))
        composeRule.runOnIdle { assertEquals("B1A", text) }
    }

    @Test
    fun `an edit the screen turns down leaves the field as it was`() {
        show { typed -> typed.takeIf { it.length <= 4 } }
        field().performTextInput("B113")
        field().performTextInput("0")
        field().assert(holds("B113"))
        composeRule.runOnIdle { assertEquals("B113", text) }
    }

    /** A field of the screen's [text] that hands it what is typed, kept on [handed], and [held]. */
    private fun showHeld(accept: (String) -> Boolean) {
        composeRule.setContent {
            held = rememberHeldText(text) { typed -> handed += typed; if (accept(typed)) text = typed }
            BasicTextField(
                held.state,
                inputTransformation = held,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                onKeyboardAction = KeyboardActions(onGo = { submitted = text }).handlerFor(ImeAction.Go, held),
            )
        }
    }

    private lateinit var held: HeldText
    private val handed = mutableListOf<String>()

    /**
     * Ctrl+Z on a hardware keyboard undoes the field's own text, going around what the screen is
     * handed as it is typed; the screen is handed the undone text all the same. Undone on the field's
     * state: Robolectric types a z for the key.
     */
    @Test
    fun `an undo of what was typed reaches the screen`() {
        showHeld { true }
        field().performTextInput("abcd")
        field().performTextInput(" e")

        composeRule.runOnIdle { held.state.undoState.undo() }

        composeRule.runOnIdle {
            assertEquals(held.state.text.toString(), text)
            assertTrue("undone: $text", text.length < "abcd e".length)
        }
    }

    /** A keyboard action right after Ctrl+Z, before a frame is drawn, reads the undone text. */
    @Test
    fun `the keyboard's action reads an undo made just before it`() {
        showHeld { true }
        field().performTextInput("abcd")
        field().performTextInput(" e")
        val node = field().fetchSemanticsNode()

        val undone = composeRule.runOnUiThread {
            held.state.undoState.undo()
            val _ = node.config[SemanticsActions.OnImeAction].action!!.invoke()
            held.state.text.toString()
        }

        assertTrue("undone: $undone", undone.length < "abcd e".length)
        assertEquals(undone, submitted)
    }

    /** Nor does Ctrl+Z bring back text the screen turned down, however often it is pressed. */
    @Test
    fun `an undo never brings back what the screen turned down`() {
        showHeld { typed -> typed.all { it.code < 128 } }
        field().performTextInput("abcd")
        field().performTextInput("\u00e9")
        field().assert(holds("abcd"))
        val before = composeRule.runOnIdle { handed.toList() }

        repeat(2) { composeRule.runOnIdle { held.state.undoState.undo() } }

        field().assert(holds("abcd"))
        composeRule.runOnIdle {
            assertEquals(before, handed)
            assertEquals("abcd", text)
        }
    }

    @Test
    fun `a value the screen sets is shown, the field's first included`() {
        text = "prefilled"
        show()
        field().assert(holds("prefilled"))
        composeRule.runOnIdle { text = "another" }
        field().assert(holds("another"))
    }

    @Test
    fun `an autofilled value is the screen's`() {
        show()
        field().performSemanticsAction(SemanticsActions.OnFillData) { val _ = it(FillableData.createFromText("B11300002")!!) }
        composeRule.runOnIdle { assertEquals("B11300002", text) }
        field().assert(holds("B11300002"))
    }

    @Test
    fun `what was typed comes back after the activity is recreated`() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            var saved by rememberSaveable { mutableStateOf("") }
            MaterialTheme { TigerDuckTextField(saved, { saved = it }, singleLine = true, shape = FieldShape) }
        }
        field().performTextInput("B11300003")

        restoration.emulateSavedInstanceStateRestore()

        field().assert(holds("B11300003"))
    }
}
