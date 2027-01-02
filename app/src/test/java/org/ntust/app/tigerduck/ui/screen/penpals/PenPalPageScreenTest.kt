package org.ntust.app.tigerduck.ui.screen.penpals

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.penpal.PenPalSwitch
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.asListed
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A pen pal's page, as iOS PenPalPage: who they are, what they share, the four switches, the report and the end. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1600dp")
class PenPalPageScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int) = composeRule.activity.getString(id)

    private val done = mutableListOf<String>()

    private fun showPage(
        allows: PenPalAllows?,
        busy: Boolean = false,
        person: ImportedPerson = penPal(MING, nickname = "阿明"),
        assignments: List<Assignment>? = null,
        showsClassTable: Boolean = false,
    ) {
        val actions = PenPalPageActions(
            rename = { done += "rename" },
            showClassTable = { done += "class table"; Unit }.takeIf { showsClassTable },
            openAssignment = { done += "assignment ${it.title}" },
            set = { switch, on -> done += "$switch $on" },
            report = { done += "report" },
            end = { done += "end" },
        )
        composeRule.setContent { MaterialTheme { PenPalPageContent(person, allows, busy, assignments, actions) } }
    }

    @Test
    fun `their own picture opens from a button labeled for TalkBack, and initials open nothing`() {
        val label = string(R.string.course_member_profile_picture)
        var picture by mutableStateOf<ImageBitmap?>(null)
        var opening by mutableStateOf(false)
        composeRule.setContent {
            MaterialTheme {
                PenPalPageContent(
                    penPal(MING), null, false, null, PenPalPageActions(openPicture = { done += "open" }),
                    picture = picture, openingPicture = opening,
                )
            }
        }
        composeRule.onNodeWithContentDescription(label).assertDoesNotExist()

        picture = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).asImageBitmap()
        composeRule.onNodeWithContentDescription(label).assertHasClickAction().performClick()
        opening = true
        composeRule.onNodeWithContentDescription(label).assertIsNotEnabled().performClick()
        assertEquals(listOf("open"), done)
    }

    private fun endRow() = composeRule.onNode(hasText(string(R.string.pen_pal_end_since).substringBefore("%"), substring = true))

    @Test
    fun `the page names them by the nickname over the school's name and the student ID, and each switch sends its turn`() {
        showPage(PenPalAllows(latestClassTable = true, pastClassTables = false, clubs = false, assignments = false))

        composeRule.onNode(hasText("阿明") and hasText("王小明") and hasText("B11300009")).performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_switch_latest)).assertIsOn().performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_switch_past)).assertIsOff().performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_switch_clubs)).assertIsOff().performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_switch_assignments)).assertIsOff()
        composeRule.onNodeWithText(string(R.string.pen_pal_report)).performClick()
        endRow().performClick()

        assertEquals(
            listOf(
                "rename", "${PenPalSwitch.LATEST_CLASS_TABLE} false", "${PenPalSwitch.PAST_CLASS_TABLES} true",
                "${PenPalSwitch.CLUBS} true", "report", "end",
            ),
            done,
        )
    }

    @Test
    fun `a nickname that is the school's name is not said twice`() {
        showPage(null, person = penPal(MING))

        composeRule.onAllNodesWithText("王小明", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `the class table and the assignments are there only while they are shared`() {
        showPage(null)

        composeRule.onNodeWithText(string(R.string.pen_pal_show_class_table)).assertDoesNotExist()
        // The section's title may read as its switch does.
        composeRule.onAllNodes(hasText(string(R.string.pen_pal_assignments_title)) and isToggleable().not()).assertCountEquals(0)
    }

    @Test
    fun `a shared class table and assignment open from the page, and sharing none left says so`() {
        val due = PenPalAssignment(41, "1151", "CS1010001", "HW 3", null, null, "", done = false).asListed()
        showPage(null, assignments = listOf(due), showsClassTable = true)

        composeRule.onNodeWithText(string(R.string.pen_pal_show_class_table)).performClick()
        composeRule.onNodeWithText("HW 3", substring = true).performClick()

        assertEquals(listOf("class table", "assignment HW 3"), done)
    }

    @Test
    fun `with every assignment done the page says there is none`() {
        showPage(null, assignments = emptyList())

        composeRule.onNodeWithText(string(R.string.pen_pal_assignments_empty)).assertExists()
    }

    @Test
    fun `while a change is out, nothing else can be changed`() {
        showPage(PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = true, assignments = false), busy = true)

        composeRule.onNodeWithText(string(R.string.pen_pal_switch_clubs)).assertIsNotEnabled().performClick()
        endRow().assertIsNotEnabled().performClick()

        assertEquals(emptyList<String>(), done)
    }

    /** iOS PenPalSwitchesModel.PenPalChangeFailure.titleKey (tigerduck-app#1230). */
    @Test
    fun `a failure names the network only when the backend was not reached, else what failed`() {
        var shown by mutableStateOf<PenPalChangeFailure?>(PenPalChangeFailure.OFFLINE)
        composeRule.setContent {
            MaterialTheme { shown?.let { PenPalChangeFailedDialog(it, onDismiss = { shown = null }) } }
        }
        val titles = mapOf(
            PenPalChangeFailure.OFFLINE to R.string.error_network_unavailable,
            PenPalChangeFailure.CHANGE to R.string.pen_pal_change_failed,
            PenPalChangeFailure.END to R.string.pen_pal_end_failed,
            PenPalChangeFailure.SAVE to R.string.bulletin_save_failed_title,
        )
        PenPalChangeFailure.entries.forEach { failure ->
            shown = failure
            composeRule.waitForIdle()

            composeRule.onNodeWithText(string(titles.getValue(failure))).assertExists()
            (titles - failure).values.forEach { composeRule.onNodeWithText(string(it)).assertDoesNotExist() }
            composeRule.onNodeWithText(string(R.string.action_got_it)).performClick()
            composeRule.waitForIdle()
            assertNull(shown)
        }
    }
}
