package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What hangs on the class table's sync is under it, and gone while it is off (iOS SyncContentToggles). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SyncContentTogglesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `Assignments is shown only while the class table syncs`() {
        var classTable by mutableStateOf(true)
        composeRule.setContent {
            SyncContentToggles(classTable = classTable, assignments = true, onClassTable = { classTable = it }, onAssignments = {})
        }
        composeRule.onNodeWithText(string(R.string.cloud_sync_class_table)).assertExists()
        composeRule.onNodeWithText(string(R.string.cloud_sync_assignments)).assertExists()
        composeRule.onNodeWithText(string(R.string.cloud_sync_course_colours)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.cloud_sync_custom_course_names)).assertDoesNotExist()

        composeRule.runOnIdle { classTable = false }

        composeRule.onNodeWithText(string(R.string.cloud_sync_class_table)).assertExists()
        composeRule.onNodeWithText(string(R.string.cloud_sync_assignments)).assertDoesNotExist()
    }
}
