package org.ntust.app.tigerduck.ui.component

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.VisualPreset
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.Date

/**
 * A Home row's time left on a running clock (Greptile on #940): it counts each second down while
 * it reads seconds, and steps down a minute as the minute left runs out, not at the clock's next
 * whole minute. The row's clock runs with the test's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AssignmentItemCountdownTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // 2026-12-21 12:00:10 in Taipei.
    private val opened = Instant.parse("2026-12-21T04:00:10Z").toEpochMilli()

    private fun assignment(dueIn: Long) = Assignment(
        assignmentId = "1",
        courseNo = "CS1001",
        courseName = "Calculus",
        title = "Homework 1",
        dueDate = Date(opened + dueIn),
    )

    private fun show(assignment: Assignment) {
        composeRule.mainClock.autoAdvance = false
        val start = composeRule.mainClock.currentTime
        composeRule.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(
                    LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck),
                    LocalAssignmentRowClock provides { opened + composeRule.mainClock.currentTime - start },
                ) {
                    AssignmentItem(assignment, onClick = {})
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
    }

    /** [ms] on, and a frame or two for the row to draw what it then reads. */
    private fun advance(ms: Long) {
        composeRule.mainClock.advanceTimeBy(ms)
        repeat(2) { composeRule.mainClock.advanceTimeByFrame() }
    }

    private fun later(id: Int, value: Int) = composeRule.activity.getString(
        id, value, composeRule.activity.getString(R.string.assignment_time_suffix_later),
    )

    private fun spokenTime(): String = composeRule.onAllNodesWithText("Homework 1").onFirst().fetchSemanticsNode()
        .config[SemanticsProperties.Text].last().text

    @Test
    fun `the seconds left count down each second, until the date comes`() {
        // Opened at 12:00:10 for 12:00:55.5, half a second off the frames' few milliseconds.
        show(assignment(dueIn = 45_500L))
        assertEquals(later(R.string.assignment_time_seconds_with_suffix, 45), spokenTime().substringBefore(","))

        advance(1_000L)
        assertEquals(later(R.string.assignment_time_seconds_with_suffix, 44), spokenTime().substringBefore(","))

        advance(30_000L)
        assertEquals(later(R.string.assignment_time_seconds_with_suffix, 14), spokenTime().substringBefore(","))

        advance(15_000L)
        assertEquals(
            "${spokenDue(Date(opened + 45_500L), Instant.ofEpochMilli(opened))}, ${composeRule.activity.getString(R.string.assignment_status_overdue)}",
            spokenTime(),
        )
    }

    @Test
    fun `a minute left steps down as it runs out, not at the clock's next whole minute`() {
        // Opened at 12:00:10 for 12:02:40.5: 2 minutes 30 seconds left.
        show(assignment(dueIn = 150_500L))
        assertEquals(later(R.string.assignment_time_minutes_with_suffix, 2), spokenTime().substringBefore(","))

        // 12:00:41, nineteen seconds before the clock's next whole minute.
        advance(31_000L)
        assertEquals(later(R.string.assignment_time_minutes_with_suffix, 1), spokenTime().substringBefore(","))

        // 12:01:41: a minute left steps down to seconds.
        advance(60_000L)
        assertEquals(later(R.string.assignment_time_seconds_with_suffix, 59), spokenTime().substringBefore(","))
    }
}
