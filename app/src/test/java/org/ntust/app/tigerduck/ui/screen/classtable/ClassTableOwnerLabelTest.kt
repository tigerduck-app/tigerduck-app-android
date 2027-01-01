package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalMark
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The owner beside the term picker (iOS ClassTableOwnerLabel): "name · credits", and on a pen
 * pal's class table their mark in the credits' place, which TalkBack reads as words.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-rUS")
class ClassTableOwnerLabelTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)

    private val ming = ImportedPerson("ming", "B11300001", "Ming", Instant.EPOCH, null, emptyList())

    private fun show(owner: String?, mark: PenPalMark?, tables: ImportedClassTables = ImportedClassTables()) {
        composeRule.setContent {
            MaterialTheme {
                ClassTableOwnerLabel(owner, credits = 20f, mark = mark, tables = tables, userName = "Duck", onImport = {}, onShow = {})
            }
        }
    }

    private fun hasStateDescription(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    private fun hasContentDescription(text: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(text))

    @Test
    fun `the owner leads the credits`() {
        show("Duck", mark = null)

        composeRule.onNodeWithText("Duck · ${string(R.string.class_table_total_credits_value, "20")}").assertExists()
    }

    @Test
    fun `a paused pen pal's mark takes the credits' place, and the switcher reads it as words`() {
        show("Ming", PenPalMark.Paused, ImportedClassTables(listOf(ming), "ming"))

        composeRule.onAllNodesWithText(string(R.string.class_table_total_credits_value, "20"), substring = true).assertCountEquals(0)
        composeRule.onNode(hasStateDescription("Ming · Paused"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a frozen pen pal's mark carries the day the class table was last read`() {
        // 3 December in Taipei, still 2 December in UTC.
        val frozen = PenPalMark.Frozen(Instant.parse("2026-12-02T18:00:00Z"))
        show("Ming", frozen)

        composeRule.onAllNodesWithText(string(R.string.class_table_total_credits_value, "20"), substring = true).assertCountEquals(0)
        composeRule.onNode(hasContentDescription("Ming · Class table as of ${frozen.spokenDay(Locale.US)}")).assertExists()
    }
}
