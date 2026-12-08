package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationMatrix
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationMatrix.Preference
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Moodle notification preferences page's list, as iOS's MoodleNotificationSettingsView: the
 * server's methods to pick from, and a switch per notification for the method picked, grouped by
 * component under the server's names. A locked switch shows, and cannot change.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h2000dp")
class MoodleNotificationListTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val processors = listOf("popup", "email", "airnotifier")

    private val matrix = MoodleNotificationMatrix(
        methods = listOf(MoodleNotificationMatrix.Method("popup", "Web"), MoodleNotificationMatrix.Method("email", "Email")),
        components = listOf(
            MoodleNotificationMatrix.Component(
                "Forum",
                listOf(Preference("message_provider_mod_forum_posts", "Subscribed forum posts", processors, setOf("popup"), emptySet())),
            ),
            MoodleNotificationMatrix.Component(
                "System",
                listOf(
                    Preference(
                        "message_provider_moodle_reportbuilderschedule", "Custom report builder schedules", processors,
                        setOf("email"), setOf("email"),
                    ),
                ),
            ),
        ),
        disablesAll = false,
    )

    @Test
    fun `each switch shows the method picked, under its component's name, and a locked one cannot change`() {
        var page by mutableStateOf(MoodleNotificationPage(matrix = matrix))
        val switched = mutableListOf<Pair<String, Boolean>>()
        composeRule.setContent {
            MoodleNotificationList(page, matrix, onMethod = { page = page.copy(chosenMethod = it) }, onSwitch = { k, on -> switched += k to on })
        }

        composeRule.onNodeWithText("Forum").assertExists()
        composeRule.onNodeWithText("System").assertExists()
        composeRule.onNodeWithText("Subscribed forum posts").assertIsOn().assertIsEnabled()
        composeRule.onNodeWithText("Custom report builder schedules").assertIsOff().assertIsEnabled()

        composeRule.onNodeWithText("Email").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Subscribed forum posts").assertIsOff().performClick()
        composeRule.onNodeWithText("Custom report builder schedules").assertIsOn().assertIsNotEnabled()
        assertEquals(listOf("message_provider_mod_forum_posts" to true), switched)
    }

    @Test
    fun `a component or a row the server sends twice is shown twice, not a crash`() {
        val twice = matrix.copy(components = matrix.components + matrix.components)

        composeRule.setContent { MoodleNotificationList(MoodleNotificationPage(matrix = twice), twice, {}, { _, _ -> }) }

        assertEquals(2, composeRule.onAllNodesWithText("Forum").fetchSemanticsNodes().size)
    }

    @Test
    fun `a row that does not list the method picked shows its switch off and dimmed`() {
        val webOnly = Preference("message_provider_mod_forum_digests", "Subscribed forum digests", listOf("popup"), setOf("popup"), emptySet())
        val shown = matrix.copy(components = listOf(MoodleNotificationMatrix.Component("Forum", listOf(webOnly))))
        composeRule.setContent {
            MoodleNotificationList(MoodleNotificationPage(matrix = shown, chosenMethod = "email"), shown, {}, { _, _ -> })
        }

        composeRule.onNodeWithText("Subscribed forum digests").assertIsOff().assertIsNotEnabled()
    }

    @Test
    fun `a save Moodle declined says so in Moodle's own words`() {
        composeRule.setContent { MoodleSaveFailureDialog(MoodleWebserviceError.Declined("nopermission", "Sorry, you may not change this.")) {} }

        composeRule.onNodeWithText("Sorry, you may not change this.").assertExists()
    }

    @Test
    fun `a save Moodle declined without words names its code`() {
        composeRule.setContent { MoodleSaveFailureDialog(MoodleWebserviceError.Declined("nopermission", " ")) {} }

        composeRule.onNodeWithText("nopermission", substring = true).assertExists()
    }

    @Test
    fun `while a write runs, no switch changes`() {
        composeRule.setContent { MoodleNotificationList(MoodleNotificationPage(matrix = matrix, isBusy = true), matrix, {}, { _, _ -> }) }

        composeRule.onNodeWithText("Subscribed forum posts").assertIsNotEnabled()
    }
}
