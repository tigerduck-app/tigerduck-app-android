package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The owner beside the term picker (iOS ClassTableOwnerLabel): "name · credits", and on a pen
 * pal's class table a mark in the credits' place while they are paused, which TalkBack reads as words.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-rUS")
class ClassTableOwnerLabelTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)

    private val ming = ImportedPerson("ming", "B11300001", "Ming", Instant.EPOCH, null, emptyList())

    private fun show(owner: String?, paused: Boolean, tables: ImportedClassTables = ImportedClassTables(), credits: Float? = 20f) {
        composeRule.setContent {
            MaterialTheme {
                ClassTableOwnerLabel(owner, credits = credits, paused = paused, tables = tables, userName = "Duck", onImport = {}, onShow = {})
            }
        }
    }

    private fun hasStateDescription(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    @Test
    fun `the owner leads the credits`() {
        show("Duck", paused = false)

        composeRule.onNodeWithText("Duck · ${string(R.string.class_table_total_credits_value, "20")}").assertExists()
    }

    @Test
    fun `a paused pen pal's mark takes the credits' place, and the switcher reads it as words`() {
        show("Ming", paused = true, ImportedClassTables(listOf(ming), "ming"))

        composeRule.onAllNodesWithText(string(R.string.class_table_total_credits_value, "20"), substring = true).assertCountEquals(0)
        composeRule.onNode(hasStateDescription("Ming · Paused"), useUnmergedTree = true).assertExists()
    }

    /** A pen pal who shares only clubs has no term, whose place stays (tigerduck-app#1360). */
    @Test
    fun `without credits the owner stands alone, and without terms the picker says nothing`() {
        composeRule.setContent {
            MaterialTheme {
                ClassTableOwnerLabel("Ming", credits = null, paused = false, tables = ImportedClassTables(), userName = "Duck", onImport = {}, onShow = {})
                SemesterPicker("1151", options = emptyList(), labelFor = { "Fall" }, onPick = {})
            }
        }

        composeRule.onNodeWithText("Ming").assertExists()
        composeRule.onNodeWithText("Fall").assertDoesNotExist()
        val person = ShownClassTable(ming, "1151", emptyList(), emptyList(), 0, true)
        assertEquals(false, person.hasTerms)
        assertEquals(true, person.copy(person = null).hasTerms)
    }

    @Test
    fun `the open terms close once there are none left`() {
        var terms by mutableStateOf(listOf("1151", "1142"))
        composeRule.setContent { MaterialTheme { SemesterPicker("1151", terms, labelFor = { "Term $it" }, onPick = {}) } }
        composeRule.onNodeWithText("Term 1151").performClick()
        composeRule.onNodeWithText("Term 1142").assertExists()

        terms = emptyList()
        composeRule.waitForIdle()
        terms = listOf("1151", "1142")
        composeRule.onNodeWithText("Term 1142").assertDoesNotExist()
    }
}
