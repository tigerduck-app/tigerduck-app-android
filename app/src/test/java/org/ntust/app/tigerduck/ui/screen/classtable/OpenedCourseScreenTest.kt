package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.screen.classtable.OpenedCourseViewModel.Shown
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** The details of a course a page only names, as iOS's `OpenedCourse` (tigerduck-app#1310). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1200dp")
class OpenedCourseScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun mainBack() = Dispatchers.resetMain()

    private val listed = Course(
        courseNo = "GE3105701", courseName = "Ethics", instructor = "Lin", credits = 2f, classroom = "TR-313",
        enrolledCount = 40, maxCount = 50, scheduleJson = """{"3":["4","3"]}""",
    )
    private val named = Shown(Course(courseNo = "GE3105701", courseName = "Moodle Ethics", instructor = ""), "Moodle Ethics")

    private fun model(held: Shown? = null, lookUp: suspend () -> Course?) = OpenedCourseViewModel(
        "1141", "GE3105701", "Moodle Ethics", held = { held }, lookUp = lookUp, unfinished = { emptyList() }, syllabus = { null },
    )

    @Test
    fun `a course not held shows its name, then what the school's query knows`() {
        val answer = CompletableDeferred<Course?>()
        val model = model { answer.await() }
        assertEquals(named, model.shown.value)

        answer.complete(listed)

        assertEquals(Shown(listed, "Ethics"), model.shown.value)
    }

    @Test
    fun `a course held here is shown as it is held, and asked of nobody`() {
        val held = Shown(listed.copy(customCourseName = "Mine"), "Mine", isWithdrawn = true)

        assertEquals(held, model(held) { error("asked") }.shown.value)
    }

    @Test
    fun `a query that fails or knows no such course leaves the name`() {
        assertEquals(named, model { throw IOException("offline") }.shown.value)
        assertEquals(named, model { null }.shown.value)
    }

    @Test
    fun `the page shows the teacher, the room and the week's periods, and no count that is not known`() {
        val credits = composeRule.activity.getString(R.string.course_detail_credits_label)
        var shown by mutableStateOf(named)
        composeRule.setContent { OpenedCourseContent(shown, emptyList(), null, null, {}) }
        composeRule.onNodeWithText("Moodle Ethics").assertExists()
        composeRule.onNodeWithText(credits).assertDoesNotExist()

        shown = Shown(listed, "Ethics")

        for (text in listOf("Ethics", "Lin", "W3, W4", "40 / 50", credits)) composeRule.onNodeWithText(text, substring = true).assertExists()
        composeRule.onNodeWithText("TR-313", substring = true).assertExists()
    }

    @Test
    fun `the route carries a name with any character`() {
        assertEquals(
            "courseMoodle/7/details/1141/GE3105701?name=A%2FB%3F%20C%26D",
            OpenedCourseRoutes.course(7, "1141", "GE3105701", "A/B? C&D"),
        )
    }
}
