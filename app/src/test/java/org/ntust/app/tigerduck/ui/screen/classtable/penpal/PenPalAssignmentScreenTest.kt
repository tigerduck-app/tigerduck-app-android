package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The page a pen pal's assignment opens from the course sheet (iOS SharedAssignmentView and
 * SharedAssignmentScreenTests): its title, when it is due and its description as the text it is,
 * and the page closes itself once the pen pal no longer lists the assignment.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PenPalAssignmentScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val due = Instant.ofEpochSecond(1_797_000_000)

    private fun assignment(title: String, due: Instant?, description: String) =
        PenPalAssignment(3, "1151", "CS1010001", title, due, cutoffAt = null, description = description, done = false)

    private val dueLabel get() = RuntimeEnvironment.getApplication().getString(R.string.assignment_detail_due)

    @Test
    fun `the page shows the title, when it is due and the description as the text it is`() {
        val assignment = assignment("作業三：二元搜尋樹 &amp; 堆積", due, "請實作二元搜尋樹的插入、刪除與搜尋。\n遲交每日扣 10 分。\n<b>a < b</b> &amp;")
        composeRule.setContent { PenPalAssignmentPage(assignment, onBack = {}) }

        composeRule.onNodeWithText("作業三：二元搜尋樹 & 堆積").assertIsDisplayed()
        composeRule.onNodeWithText(dueLabel).assertIsDisplayed()
        composeRule.onNodeWithText("12/11 22:40").assertIsDisplayed()
        composeRule.onNodeWithText("遲交每日扣 10 分。", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("<b>a < b</b> &amp;", substring = true).assertIsDisplayed()
    }

    @Test
    fun `an assignment with no due time and no description shows its title alone`() {
        composeRule.setContent { PenPalAssignmentPage(assignment("期末專題提案", due = null, description = " \n"), onBack = {}) }

        composeRule.onNodeWithText("期末專題提案").assertIsDisplayed()
        composeRule.onNodeWithText(dueLabel).assertDoesNotExist()
    }

    @Test
    fun `the page closes once the pen pal no longer lists the assignment`() {
        var listed: PenPalAssignment? by mutableStateOf(assignment("還開著的作業", due = null, description = "內文"))
        var closed = 0
        composeRule.setContent { PenPalAssignmentPage(listed, onBack = { closed++ }) }
        composeRule.onNodeWithText("內文").assertIsDisplayed()
        assertEquals(0, closed)

        listed = null
        composeRule.waitForIdle()

        assertEquals(1, closed)
        composeRule.onNodeWithText("內文").assertDoesNotExist()
    }

    @Test
    fun `the due time is written as on the iPhone, with seconds only when there are any`() {
        assertEquals("12/11 22:40", penPalDueText(due))
        assertEquals("12/11 22:40:45", penPalDueText(due.plusSeconds(45)))
    }
}
