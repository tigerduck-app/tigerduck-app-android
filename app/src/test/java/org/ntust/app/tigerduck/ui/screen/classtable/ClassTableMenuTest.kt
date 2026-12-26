package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.LocalOpenPageSettings
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class, qualifiers = "w400dp-h2000dp")
class ClassTableMenuTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int) = composeRule.activity.getString(id)

    /** What the menu was asked for: a close, or the settings of a page. */
    private val asked = mutableListOf<String>()

    private fun showMenu(onClubTerm: Boolean = true) {
        composeRule.setContent {
            CompositionLocalProvider(LocalOpenPageSettings provides { asked += "settings of $it" }) {
                MaterialTheme {
                    Column {
                        OwnClassTableMenuItems(
                            onAddCourse = {},
                            onSubscribeClubs = { asked += "subscribe clubs" }.takeIf { onClubTerm },
                            shareEnabled = true,
                            onShare = { asked += "share" },
                            exports = ClassTableExports(onScreenshot = {}, onCalendar = { asked += "export ICS" }),
                            onReset = {},
                            close = { asked += "close" },
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `the menu runs as on the iPhone, from Add Course down to Settings and Reset, with no import`() {
        showMenu()
        composeRule.onNodeWithText(string(R.string.class_table_import)).assertDoesNotExist()
        val order = listOf(
            R.string.add_course_title,
            R.string.class_table_subscribe_clubs,
            R.string.class_table_share,
            R.string.class_table_export_screenshot,
            R.string.class_table_export_ics,
            R.string.action_settings,
            R.string.class_table_reset_title,
        )
        val tops = order.map { composeRule.onNodeWithText(string(it)).fetchSemanticsNode().boundsInRoot.top }

        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun `Settings closes the menu and opens the class table's settings`() {
        showMenu()
        composeRule.onNodeWithText(string(R.string.action_settings)).performClick()
        assertEquals(listOf("close", "settings of ${PageSettings.CLASS_TABLE}"), asked)
    }

    @Test
    fun `Share class table shares it`() {
        showMenu()

        composeRule.onNodeWithText(string(R.string.class_table_share)).assertIsEnabled().performClick()
        assertEquals(listOf("share"), asked)
    }

    @Test
    fun `Subscribe to Clubs opens the club subscriptions`() {
        showMenu()

        composeRule.onNodeWithText(string(R.string.class_table_subscribe_clubs)).assertIsEnabled().performClick()
        assertEquals(listOf("subscribe clubs"), asked)
    }

    /** As iOS's `.disabled(!showsClubs)`: clubs are drawn on the calendar's current term alone, so subscribing is offered there alone. */
    @Test
    fun `Subscribe to Clubs is greyed out off the term clubs are drawn on`() {
        showMenu(onClubTerm = false)

        composeRule.onNodeWithText(string(R.string.class_table_subscribe_clubs)).assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `Export ICS exports the term as a calendar file`() {
        showMenu()

        composeRule.onNodeWithText(string(R.string.class_table_export_ics)).assertIsEnabled().performClick()
        assertEquals(listOf("export ICS"), asked)
    }

    private fun showPersonMenu(
        exportEnabled: Boolean = true,
        calendarEnabled: Boolean = true,
        penPal: Boolean = false,
        picked: MutableList<String> = mutableListOf(),
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalOpenPageSettings provides { picked += "settings of $it" }) {
                MaterialTheme {
                    Column {
                        PersonClassTableMenuItems(
                            exports = ClassTableExports(
                                onScreenshot = { picked += "export" }.takeIf { exportEnabled },
                                onCalendar = { picked += "export ICS" }.takeIf { calendarEnabled },
                            ),
                            onRename = { picked += "rename" },
                            isPenPal = penPal,
                            onDelete = { picked += "delete" },
                            close = { picked += "close" },
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `someone else's menu exports, then what applies to the person, Settings above the delete`() {
        val picked = mutableListOf<String>()
        showPersonMenu(picked = picked)
        composeRule.onNodeWithText(string(R.string.class_table_import)).assertDoesNotExist()
        val order = listOf(
            R.string.class_table_export_screenshot,
            R.string.class_table_export_ics,
            R.string.class_table_rename_title,
            R.string.action_settings,
            R.string.class_table_remove,
        )
        val items = order.map { composeRule.onNodeWithText(string(it)) }
        val tops = items.map { it.fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)

        items.forEach { it.performClick() }
        assertEquals(
            listOf("export", "export ICS", "rename", "close", "settings of ${PageSettings.CLASS_TABLE}", "delete"),
            picked,
        )
    }

    @Test
    fun `a pen pal's menu ends the pairing where another's removes the class table, as iOS`() {
        val picked = mutableListOf<String>()
        showPersonMenu(penPal = true, picked = picked)

        composeRule.onNodeWithText(string(R.string.class_table_remove)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.class_table_rename_title)).performClick()
        composeRule.onNodeWithText(string(R.string.action_settings)).assertExists()
        composeRule.onNodeWithText(string(R.string.pen_pal_end)).performClick()
        assertEquals(listOf("rename", "delete"), picked)
    }

    @Test
    fun `someone else's class table can't be exported with no grid drawn`() {
        showPersonMenu(exportEnabled = false)
        composeRule.onNodeWithText(string(R.string.class_table_export_screenshot)).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.class_table_export_ics)).assertIsEnabled()
    }

    @Test
    fun `Export ICS is greyed out when it cannot act`() {
        val picked = mutableListOf<String>()
        showPersonMenu(calendarEnabled = false, picked = picked)
        composeRule.onNodeWithText(string(R.string.class_table_export_ics)).assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), picked)
    }
}
