package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A pen pal's page, as iOS PenPalSwitchesView: the header, the three switches and the end. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PenPalSwitchesScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int) = composeRule.activity.getString(id)

    private val done = mutableListOf<String>()

    private fun showPage(allows: PenPalAllows?, busy: Boolean = false) {
        val person = penPal(MING, nickname = "阿明")
        composeRule.setContent {
            MaterialTheme {
                PenPalSwitches(person, allows, busy, onSet = { shared, on -> done += "$shared $on" }, onEnd = { done += "end" })
            }
        }
    }

    @Test
    fun `the header names the school's name and the student ID, never the nickname, and each switch sends its turn`() {
        showPage(PenPalAllows(liveClassTable = true, clubs = false, assignments = false))

        composeRule.onNodeWithText("王小明", substring = true).assertExists()
        composeRule.onNodeWithText("B11300009", substring = true).assertExists()
        composeRule.onNodeWithText("阿明").assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.pen_pal_switch_live)).assertIsOn().performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_switch_clubs)).assertIsOff().performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_switch_assignments)).assertIsOff()
        composeRule.onNodeWithText(string(R.string.pen_pal_end)).performClick()

        assertEquals(listOf("${PenPalShared.CLASS_TABLE} false", "${PenPalShared.CLUBS} true", "end"), done)
    }

    @Test
    fun `while a change is out, nothing else can be changed`() {
        showPage(PenPalAllows(liveClassTable = true, clubs = true, assignments = false), busy = true)

        composeRule.onNodeWithText(string(R.string.pen_pal_switch_clubs)).assertIsNotEnabled().performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_end)).assertIsNotEnabled().performClick()

        assertEquals(emptyList<String>(), done)
    }
}
