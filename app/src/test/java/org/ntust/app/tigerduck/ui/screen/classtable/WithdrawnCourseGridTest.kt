package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.clubs.ClubActivityKind
import org.ntust.app.tigerduck.clubs.ClubOccurrence
import org.ntust.app.tigerduck.data.model.TimetablePeriod
import org.ntust.app.tigerduck.shared.Course
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The courses withdrawn from on the class table: grey, marked, and never in a period another course takes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WithdrawnCourseGridTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    private fun course(no: String, name: String, vararg meets: Pair<Int, List<String>>) =
        Course.fromSchedule(courseNo = no, courseName = name, classroom = "T4-501", schedule = meets.toMap())

    private val compilers = course("CC901", "Compilers", 1 to listOf("3"))
    private val discrete = course("CC902", "Discrete Math", 1 to listOf("2", "3", "4"), 3 to listOf("6", "7"))
    private val periods = ClassTableCellLayout.activePeriods(listOf(compilers, discrete))

    private fun rows(block: WithdrawnBlock) = periods.drop(block.firstRow).take(block.span).map(TimetablePeriod::id)

    @Test
    fun `a period another course takes is that course's, and parts the block around it`() {
        val monday = WithdrawnBlock.of(listOf(discrete), listOf(compilers), periods, weekday = 1)

        assertEquals(listOf(listOf("2"), listOf("4")), monday.map(::rows))
        assertEquals(listOf(listOf("6", "7")), WithdrawnBlock.of(listOf(discrete), listOf(compilers), periods, weekday = 3).map(::rows))
        assertTrue(WithdrawnBlock.of(listOf(discrete), listOf(compilers), periods, weekday = 2).isEmpty())
    }

    @Test
    fun `a period a club's activity meets is the club's`() {
        val club = ClubOccurrence(
            id = 1, clubId = 1, clubName = "Chess", color = 0x336699, priority = 0, day = "2026-11-11",
            start = 14 * 60 + 30, end = 15 * 60, location = "", kind = ClubActivityKind.Event, name = "Practice", content = "",
        )

        assertEquals(listOf(listOf("6")), WithdrawnBlock.of(listOf(discrete), emptyList(), periods, weekday = 3, listOf(club)).map(::rows))
    }

    @Test
    fun `two withdrawn courses in one period draw the first`() {
        val other = course("CC903", "Optics", 3 to listOf("7", "8"))
        val blocks = WithdrawnBlock.of(listOf(discrete, other), emptyList(), periods, weekday = 3)

        assertEquals(listOf("CC902" to listOf("6", "7"), "CC903" to listOf("8")), blocks.map { it.course.courseNo to rows(it) })
    }

    private val tapped = mutableListOf<String>()
    private val deleted = mutableListOf<String>()

    private fun show(editable: Boolean) = composeRule.setContent {
        TimetableGrid(
            courses = listOf(compilers), withdrawn = listOf(discrete),
            showRoomHints = true,
            weekdays = listOf(1, 2, 3, 4, 5),
            periods = periods,
            courseNosWithAssignments = setOf("CC902"),
            editable = editable,
            onSelect = { course, weekday, period -> tapped += "${course.courseNo} $weekday $period" },
            onDelete = { deleted += it.courseNo },
        )
    }

    /** The blocks alone, whose long press the grid would vibrate for through the app's own setting. */
    private fun showBlocks(menu: Boolean) = composeRule.setContent {
        Box(Modifier.size(400.dp, 800.dp)) {
            WithdrawnCourseBlocks(
                listOf(discrete), listOf(compilers), listOf(1, 2, 3, 4, 5), periods, left = 0.dp, dayColWidth = 80.dp, cellHeight = 52.dp,
                WithdrawnBlockActions({ course, weekday, period -> tapped += "${course.courseNo} $weekday $period" }, if (menu) ({}) else null) {
                    deleted += it.courseNo
                },
            )
        }
    }

    private val mark get() = text(R.string.score_grade_withdrew)
    private fun nodes() = composeRule.onAllNodes(hasContentDescription("Discrete Math", substring = true))
    private fun labels() = nodes().fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty() }

    @Test
    fun `the grid draws each block as withdrawn, and opens the course on a tap`() {
        show(editable = true)

        assertEquals(3, labels().size)
        assertTrue(labels().toString(), labels().all { it.endsWith(mark) })
        nodes()[2].performClick()
        assertEquals(listOf("CC902 3 6"), tapped)
    }

    @Test
    fun `a long press offers only the course's removal`() {
        showBlocks(menu = true)

        nodes()[2].performTouchInput { longClick() }
        composeRule.onNodeWithText(text(R.string.class_table_rename_title)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.class_table_pick_color)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.class_table_delete)).performClick()
        assertEquals(listOf("CC902"), deleted)
    }

    @Test
    fun `someone else's has no menu`() {
        show(editable = false)

        nodes()[2].performTouchInput { longClick() }
        composeRule.onNodeWithText(text(R.string.class_table_delete)).assertDoesNotExist()
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun `the course detail has a grade row once there is one`() {
        var grade by mutableStateOf<String?>(null)
        composeRule.setContent {
            CourseDetailContent(
                course = discrete, title = "Discrete Math", classroom = "T4-501", timeRange = null, assignments = emptyList(),
                onRename = null, onOpenInMoodle = null, finalGrade = grade,
            )
        }
        composeRule.onNodeWithText(text(R.string.course_detail_grade_label)).assertDoesNotExist()
        grade = "A+"
        composeRule.onNodeWithText(text(R.string.course_detail_grade_label)).assertExists()
        composeRule.onNodeWithText("A+").assertExists()
    }

    @Test
    fun `the course detail says it was withdrawn from, and no other's does`() {
        var withdrawn by mutableStateOf(true)
        composeRule.setContent {
            CourseDetailContent(
                course = discrete, title = "Discrete Math", classroom = "T4-501", timeRange = null, assignments = emptyList(),
                onRename = null, onOpenInMoodle = null, isWithdrawn = withdrawn,
            )
        }
        composeRule.onNodeWithText(mark).assertExists()
        withdrawn = false
        composeRule.waitForIdle()
        composeRule.onNodeWithText(mark).assertDoesNotExist()
    }
}
