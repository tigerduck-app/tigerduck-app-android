package org.ntust.app.tigerduck.ui.screen.settings

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.push.DevicePushSwitch
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Settings' switch for the pen pal notifications, as iOS's PenPalNotificationsToggle. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PenPalNotificationsRowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Application get() = RuntimeEnvironment.getApplication()
    private var push by mutableStateOf(DevicePushSwitch.State(on = true))
    private val turned = mutableListOf<Boolean>()

    private fun string(id: Int) = context.getString(id)
    private fun row() = composeRule.onNodeWithText(string(R.string.settings_pen_pal_notifications))

    private fun showRow(signedIn: Boolean = true) = composeRule.setContent {
        MaterialTheme {
            PenPalNotificationsRow(
                SettingsState(schoolSignedIn = signedIn, pairsPenPals = true), push, SystemPermissions(context),
                onTurn = { turned += it }, onFailureSeen = { push = push.copy(failed = false) },
            )
        }
    }

    @Test
    fun `the row shows the switch as the backend took it, and waits while a change is out`() {
        showRow()
        row().assertIsOn().performClick()
        assertEquals(listOf(false), turned)
        row().assertIsOn()

        push = DevicePushSwitch.State(on = true, busy = true)
        composeRule.waitForIdle()
        row().assertIsNotEnabled()
        push = DevicePushSwitch.State(on = false)
        composeRule.waitForIdle()
        row().assertIsOff()
    }

    @Test
    fun `turned on with notifications allowed it asks for nothing more`() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        push = DevicePushSwitch.State(on = false)
        showRow()

        row().performClick()

        assertEquals(listOf(true), turned)
    }

    @Test
    fun `a change not taken says so once`() {
        push = DevicePushSwitch.State(on = true, failed = true)
        showRow()

        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertExists()
        composeRule.onNodeWithText(string(R.string.action_got_it)).performClick()

        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertDoesNotExist()
    }

    @Test
    fun `signed out the row is off and says what it needs`() {
        showRow(signedIn = false)

        row().assertIsOff().performClick()

        assertEquals(string(R.string.settings_gate_school_sign_in), ShadowToast.getTextOfLatestToast())
        assertEquals(emptyList<Boolean>(), turned)
    }
}
