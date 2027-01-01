package org.ntust.app.tigerduck.ui.screen.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.AssignmentFilter
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.component.AssignmentItem
import org.ntust.app.tigerduck.ui.component.LocalAssignmentRowClock
import org.ntust.app.tigerduck.ui.component.spokenDue
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.VisualPreset
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.Date

/**
 * Home's 全部 list on a running clock, its rows and its order on the test's own: a row whose due
 * time passes at hh:mm:55 turns past due and moves among the past ones in the same frame, not
 * five seconds later at the next whole minute.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HomeAssignmentListingTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // 2026-12-21 12:00:30 in Taipei.
    private val opened = Instant.parse("2026-12-21T04:00:30Z").toEpochMilli()

    private fun assignment(id: String, dueIn: Long) = Assignment(
        assignmentId = id,
        courseNo = "CS1001",
        courseName = "Calculus",
        title = "Homework $id",
        dueDate = Date(opened + dueIn),
    )

    private fun show(vararg assignments: Assignment) {
        composeRule.mainClock.autoAdvance = false
        val start = composeRule.mainClock.currentTime
        val clock = { opened + composeRule.mainClock.currentTime - start }
        val inputs = HomeListInputs(assignments.toList(), emptySet(), emptySet())
        val tabs = HomeAssignmentTabs(AppPreferences(composeRule.activity)).apply { select(AssignmentFilter.ALL) }
        composeRule.setContent {
            val scope = rememberCoroutineScope()
            val listing = remember { HomeAssignmentListing(flowOf(inputs), tabs, scope, clock, courseIgnored = { _, _ -> emptySet() }, isFrozen = { false }) }
            val shown by listing.shown.collectAsState()
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(
                    LocalVisualStylePolicy provides VisualStylePolicy(VisualPreset.TigerDuck),
                    LocalAssignmentRowClock provides clock,
                ) {
                    Column { shown.list.forEach { key(it.assignmentId) { AssignmentItem(it, onClick = {}) } } }
                }
            }
        }
        repeat(2) { composeRule.mainClock.advanceTimeByFrame() }
    }

    /** [ms] on, and a frame or two for the list and its rows to draw what they then read. */
    private fun advance(ms: Long) {
        composeRule.mainClock.advanceTimeBy(ms)
        repeat(2) { composeRule.mainClock.advanceTimeByFrame() }
    }

    /** Each row's texts as TalkBack reads them, the rows top to bottom; the time last. */
    private fun rows(): List<List<String>> = composeRule.onAllNodesWithText("Homework", substring = true)
        .fetchSemanticsNodes()
        .map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    private fun titles() = rows().map { texts -> texts.first { it.startsWith("Homework") } }

    private fun spokenTime(id: String) = rows().first { "Homework $id" in it }.last()

    private fun overdue(dueIn: Long) =
        "${spokenDue(Date(opened + dueIn), Instant.ofEpochMilli(opened))}, ${composeRule.activity.getString(R.string.assignment_status_overdue)}"

    @Test
    fun `a row whose due time passes turns past due and moves among the past ones in the same frame`() {
        // Opened at 12:00:30 for 12:00:55.5, half a second off the frames' few milliseconds.
        show(assignment("A", dueIn = 25_500L), assignment("B", dueIn = 10 * 60_000L))
        assertEquals(listOf("Homework A", "Homework B"), titles())

        // 12:00:55.3: still ahead.
        advance(25_300L)
        assertEquals(listOf("Homework A", "Homework B"), titles())

        // 12:00:55.7, four seconds before the clock's next whole minute: past due, and moved.
        advance(400L)
        assertEquals(overdue(dueIn = 25_500L), spokenTime("A"))
        assertEquals(listOf("Homework B", "Homework A"), titles())
    }
}
