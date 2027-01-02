package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import java.lang.reflect.Type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleAssignmentEntry
import org.ntust.app.tigerduck.data.moodle.MoodleCacheContext
import org.ntust.app.tigerduck.data.moodle.MoodleCachePort
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.StubMoodleCourseApi
import org.ntust.app.tigerduck.data.moodle.testRecord
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The grades list holds the items not graded yet, and an assignment's opens its page. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleGradesListTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val opened = mutableListOf<String>()

    @After
    fun tearDown() = scope.cancel()

    private fun item(id: Int, module: String, cmid: Int, grade: String?, number: Int = 0, hidden: Boolean = false, feedback: String = "") =
        MoodleGradeItem(id, "Item $id", "mod", module, cmid, grade, 100.0, hidden, feedback, number)

    private val api = object : StubMoodleCourseApi() {
        override suspend fun functions() = setOf(MoodleCourseApi.GRADE_ITEMS_FUNCTION)
        override suspend fun gradeItems(courseId: Int) = listOf(
            item(1, "assign", 10, grade = "90.00", feedback = "Good"),
            item(2, "assign", 20, grade = null),
            item(3, "quiz", 30, grade = null),
            item(4, "assign", 20, grade = null, number = 1000),
            item(5, "quiz", 50, grade = "80.00", hidden = true, feedback = "Not yet"),
            item(6, "assign", 60, grade = "70.00", feedback = "Late"),
        )
    }

    private val cache = object : MoodleCachePort {
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? = null
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = Unit
    }

    @Before
    fun show() {
        val store = MoodleCourseStore(5, emptyList(), emptyList(), api, MoodleCacheContext("B1", cache, { true }), scope)
        val entries = listOf(1, 2).map { MoodleAssignmentEntry(testRecord(it), null) }
        composeRule.setContent { GradesList(store, browserPreference = "", entries) { opened += it.assignmentId } }
        composeRule.waitUntil(5_000) { runCatching { row(1).assertExists() }.isSuccess }
    }

    private fun row(id: Int) = composeRule.onNodeWithContentDescription("Item $id")

    /** The Markdown a feedback is written in is parsed on a thread of its own, which the rule does not wait for. */
    private fun awaitFeedback(text: String) = composeRule.waitUntil(5_000) {
        composeRule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun says(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    @Test
    fun `an assignment opens its page, graded or not`() {
        row(2).assert(hasClickAction()).performClick()
        row(1).performClick()
        assertEquals(listOf("2", "1"), opened)
    }

    @Test
    fun `an item that is no assignment of the course's opens nothing`() {
        row(3).performClick()
        row(4).performClick()
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `an item without a grade to show says it is not released`() {
        val pending = composeRule.activity.getString(R.string.course_moodle_grade_pending)
        row(2).assert(says(pending))
        row(5).assert(says(pending))
    }

    @Test
    fun `an assignment's feedback in the gradebook is read here, without opening it`() {
        val feedback = composeRule.onNodeWithText(composeRule.activity.getString(R.string.assignment_detail_feedback))
        composeRule.onNodeWithText("Good").assertDoesNotExist()

        feedback.assert(says(composeRule.activity.getString(R.string.course_moodle_grade_collapsed))).performClick()

        awaitFeedback("Good")
        feedback.assert(says(composeRule.activity.getString(R.string.course_moodle_grade_expanded)))
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `an assignment the app has no record of, as in a past term, shows its feedback at a tap and promises no page`() {
        composeRule.onNodeWithText("Late").assertDoesNotExist()
        row(6).performClick()
        awaitFeedback("Late")
        assertEquals(emptyList<String>(), opened)
        composeRule.onAllNodesWithTag(GRADE_OPENS_TAG, useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun `a row with nothing to open or show is no button, and held still offers Moodle`() {
        row(3).assertHasNoClickAction().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
        row(3).performTouchInput { longClick() }
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.action_open_in_moodle)).assertExists()
    }

    @Test
    fun `a screen reader can hold such a row too`() {
        row(3).performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.action_open_in_moodle)).assertExists()
    }
}
