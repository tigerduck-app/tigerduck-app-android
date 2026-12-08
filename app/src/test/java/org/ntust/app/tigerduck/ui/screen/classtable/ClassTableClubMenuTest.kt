package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A club block's long-press menu on the user's own class table (ClubIgnoreTests.blockMenu on iOS):
 * Edit color, Ignore activity or Stop ignoring activity, then Unsubscribe; an ignored block reads
 * "Ignored" after the club's name. Someone else's table has no menu.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ClassTableClubMenuTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    private val chess = ClubOccurrence(
        id = 1, clubId = 9001, clubName = "Chess Club", color = 0x3366CC, priority = 0, day = "2026-11-09",
        start = 19 * 60, end = 21 * 60, location = "TR-412", kind = ClubActivityKind.Event, name = "Practice", content = "",
    )

    private val picked = mutableListOf<String>()
    private val menu = ClubBlockMenu(
        onPickColor = { picked += "color ${it.id}" },
        onSetIgnored = { club, ignore -> picked += "ignore ${club.id} $ignore" },
        onUnsubscribe = { picked += "unsubscribe ${it.clubId}" },
    )

    private fun periods(club: ClubOccurrence) =
        ClassTableClubLayout.activePeriods(ClassTableCellLayout.activePeriods(emptyList()), mapOf(1 to listOf(club)))

    /** The block's column as the grid places it on the user's own table, with no app vibration. */
    private fun show(club: ClubOccurrence) {
        composeRule.setContent {
            Box(Modifier.size(400.dp, 1200.dp)) {
                ClassTableClubColumn(
                    listOf(club), emptyList(), weekday = 1, periods = periods(club), x = 0.dp, width = 80.dp, cellHeight = 52.dp,
                    actions = ClubBlockActions(onTap = {}, menu = menu, onLongPress = null),
                )
            }
        }
    }

    /** Someone else's table: the whole grid, which drops the menu. */
    private fun showNotEditable(club: ClubOccurrence) {
        val clubs = mapOf(1 to listOf(club))
        composeRule.setContent {
            TimetableGrid(
                courses = emptyList(),
                showRoomHints = true,
                weekdays = ClassTableClubLayout.activeWeekdays(listOf(1, 2, 3, 4, 5), clubs),
                periods = periods(club),
                courseNosWithAssignments = emptySet(),
                editable = false,
                clubs = clubs,
                clubMenu = menu,
            )
        }
    }

    private fun block() = composeRule.onNode(hasContentDescription("Chess Club", substring = true))

    private fun label(): String =
        block().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()

    @Test
    fun `the menu offers the color, the ignore and the unsubscribe, each for that activity and club`() {
        show(chess)
        assertTrue(label(), label().startsWith("Chess Club, Practice"))

        block().performTouchInput { longClick() }
        composeRule.onNodeWithText(text(R.string.class_table_club_color_picker_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.class_table_club_unsubscribe_action)).assertExists()
        composeRule.onNodeWithText(text(R.string.class_table_club_ignore_activity)).performClick()

        block().performTouchInput { longClick() }
        composeRule.onNodeWithText(text(R.string.class_table_club_unsubscribe_action)).performClick()

        assertEquals(listOf("ignore 1 true", "unsubscribe 9001"), picked)
    }

    @Test
    fun `an ignored activity offers to stop ignoring it and reads Ignored after the club's name`() {
        show(chess.copy(isIgnored = true))
        val ignored = text(R.string.a11y_class_table_club_ignored)
        assertTrue(label(), label().startsWith("Chess Club, $ignored, Practice"))

        block().performTouchInput { longClick() }
        composeRule.onNodeWithText(text(R.string.class_table_club_ignore_activity_undo)).performClick()

        assertEquals(listOf("ignore 1 false"), picked)
    }

    @Test
    fun `someone else's class table has no menu`() {
        showNotEditable(chess)

        block().performTouchInput { longClick() }

        composeRule.onNodeWithText(text(R.string.class_table_club_unsubscribe_action)).assertDoesNotExist()
    }
}
