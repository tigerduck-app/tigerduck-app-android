package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.util.testSession
import org.ntust.app.tigerduck.shared.Course
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The question before a course is deleted from the class table, and whom and which term a yes is for. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class CourseDeletionTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val school = testSession()
    private val questions = CourseDeletionViewModel(school)
    private val deleted = mutableListOf<String>()
    private val calculus = Course(courseNo = "CS1001301", courseName = "Calculus")

    /** The term on screen; null for no table of the user's own, as signed out: the page asks the account itself. */
    private var term by mutableStateOf<String?>("1151")

    private fun show() = composeRule.setContent { CourseDeletionDialog(questions, term) { deleted += it } }

    private fun ask() {
        composeRule.runOnIdle { questions.ask(calculus, "1151") }
        composeRule.waitForIdle()
    }

    private fun title() = composeRule.onNodeWithText("Delete Calculus?")
    private fun tap(id: Int) {
        composeRule.onNodeWithText(composeRule.activity.getString(id)).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `a course goes only once the student says so`() {
        show()
        ask()
        title().assertExists()
        assertEquals(emptyList<String>(), deleted)

        tap(R.string.action_cancel)
        title().assertDoesNotExist()
        assertEquals(emptyList<String>(), deleted)

        ask()
        tap(R.string.class_table_delete)
        title().assertDoesNotExist()
        assertEquals(listOf("CS1001301"), deleted)
    }

    @Test
    fun `a second tap on the yes deletes nothing more`() {
        questions.ask(calculus, "1151")
        repeat(2) { questions.confirm("1151") { deleted += it } }
        assertEquals(listOf("CS1001301"), deleted)
    }

    @Test
    fun `a course with a name of the student's own is asked about by it`() {
        show()
        composeRule.runOnIdle { questions.ask(calculus.copy(customCourseName = "Math"), "1151") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete Math?").assertExists()
    }

    @Test
    fun `a yes after the account signed out, or the same student signed in again, deletes nothing`() {
        show()
        ask()
        // The page has not heard yet: the question is still up, and answered.
        school.signIns.end()
        school.signIns.open()
        tap(R.string.class_table_delete)

        assertEquals(emptyList<String>(), deleted)
        assertNull(questions.asked.value)
    }

    @Test
    fun `a yes for another term than the one now shown deletes nothing`() {
        questions.ask(calculus, "1151")
        questions.confirm("1142") { deleted += it }
        assertEquals(emptyList<String>(), deleted)
    }

    @Test
    fun `the question goes with its term, and with the user's own table`() {
        show()
        for (next in listOf("1142", null)) {
            term = "1151"
            ask()
            title().assertExists()
            term = next
            composeRule.waitForIdle()
            title().assertDoesNotExist()
            assertNull("it would come back with the term", questions.asked.value)
        }
        assertEquals(emptyList<String>(), deleted)
    }
}
