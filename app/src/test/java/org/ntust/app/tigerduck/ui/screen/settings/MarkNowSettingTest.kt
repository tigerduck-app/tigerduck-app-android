package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The class table settings' "Mark current time" row. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MarkNowSettingTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the switch is on, and turned off reaches the class table`() {
        val app = RuntimeEnvironment.getApplication()
        val mark = AppPreferences(app).marksNowOnClassTable
        rule.setContent { MaterialTheme { MarkNowSetting(mark) } }
        val row = rule.onNodeWithText(app.getString(R.string.settings_class_table_mark_now))

        row.assertIsOn().performClick()

        row.assertIsOff()
        assertFalse(mark.flow.value)
    }
}
