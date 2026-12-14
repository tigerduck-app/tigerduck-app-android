// Drives the warning popup down the path a launch-prompt refusal takes on a
// phone: the system prompt covers the activity (pause), MainActivityHost's
// callback hands the answer to SystemPermissions.recordLaunchPromptResult,
// and the activity resumes — where the popup's ON_RESUME re-check has to pick
// the refusal up. SystemPermissionsWarningTest pins which permissions are
// listed; this pins that the popup actually shows them, and what each way of
// leaving it does. Without it, a break between the callback and the popup
// would leave the user unable to reach 以後不再提醒 while every list test
// still passed.

package org.ntust.app.tigerduck.ui.component

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.notification.DeviceSkin
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
// API 33, the first with POST_NOTIFICATIONS.
@Config(application = Application::class, sdk = [Build.VERSION_CODES.TIRAMISU])
class PermissionWarningDialogHostTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Application
    private lateinit var systemPermissions: SystemPermissions

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        systemPermissions = SystemPermissions(context)
        composeRule.setContent { PermissionWarningDialogHost(systemPermissions) }
    }

    private fun text(@StringRes id: Int) = context.getString(id)

    private fun popup() = composeRule.onNodeWithText(text(R.string.permission_warning_title))

    /** The launch prompt covers the activity, is answered, and closes. */
    private fun answerLaunchPrompt(granted: Boolean) {
        val scenario = composeRule.activityRule.scenario
        scenario.moveToState(Lifecycle.State.STARTED)
        if (granted) shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        systemPermissions.recordLaunchPromptResult(granted)
        scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
    }

    /** The user goes to another app, or the system settings, and comes back. */
    private fun leaveAndReturn() {
        val scenario = composeRule.activityRule.scenario
        scenario.moveToState(Lifecycle.State.STARTED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
    }

    @Test
    fun `a refused launch prompt brings up the popup once the prompt closes`() {
        popup().assertDoesNotExist()

        answerLaunchPrompt(granted = false)

        popup().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.permission_notifications_name)).assertIsDisplayed()
    }

    @Test
    fun `an allowed launch prompt brings up nothing`() {
        answerLaunchPrompt(granted = true)

        popup().assertDoesNotExist()
    }

    @Test
    fun `closing the popup keeps that refusal from coming back on the next resume`() {
        answerLaunchPrompt(granted = false)

        composeRule.onNodeWithText(text(R.string.permission_warning_action_later)).performClick()
        popup().assertDoesNotExist()

        leaveAndReturn()
        popup().assertDoesNotExist()
    }

    @Test
    fun `ticking the mute closes the popup and stops the launch prompt`() {
        answerLaunchPrompt(granted = false)

        composeRule.onNodeWithText(text(R.string.permission_warning_mute_item)).performClick()

        popup().assertDoesNotExist()
        assertFalse(systemPermissions.shouldRequestNotificationsAtLaunch())
    }

    @Test
    fun `go to settings opens the notification page, and coming back with them on clears the popup`() {
        answerLaunchPrompt(granted = false)

        composeRule.onNodeWithText(text(R.string.action_go_to_settings)).performClick()
        assertEquals(
            Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            shadowOf(context).nextStartedActivity?.action,
        )

        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        leaveAndReturn()
        popup().assertDoesNotExist()
    }

    @Test
    fun `a battery row vivo turned off says what to set in vivo's own battery manager`() {
        // The launch banked the battery as allowed; vivo's default mode leaves the app off the whitelist.
        systemPermissions.deviceSkin = { DeviceSkin(36, "vivo", "vivo", null, null, vivoOverseas = true) }
        shadowOf(context.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(context.packageName, false)
        leaveAndReturn()

        popup().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.permission_battery_optimization_description_vivo, "vivo"))
            .assertIsDisplayed()
    }

    @Test
    fun `on vivo, going to the battery settings lists where to tap, and names the first tap again`() {
        systemPermissions.deviceSkin = { DeviceSkin(36, "vivo", "vivo", null, null, vivoOverseas = true) }
        val labels = mapOf(
            "vivo_power_usage_summary_title" to "Battery",
            "background_power_manage" to "Background power consumption management",
            "allow_background_power_consumption" to "Allow background power consumption",
        )
        systemPermissions.readSettingsLabel = { labels[it.name] }
        shadowOf(context.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(context.packageName, false)
        leaveAndReturn()

        composeRule.onNodeWithText(text(R.string.action_go_to_settings)).performClick()
        // The labels are read off the main thread.
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(text(R.string.permission_battery_guide_title)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(context.getString(R.string.permission_battery_guide_intro, "vivo")).assertIsDisplayed()
        composeRule.onNodeWithText("1. " + context.getString(R.string.permission_battery_guide_step_first, "Battery"))
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            "2. " + context.getString(R.string.permission_battery_guide_step, "Background power consumption management"),
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            "3. " + context.getString(R.string.permission_battery_guide_step_last, "Allow background power consumption"),
        ).assertIsDisplayed()
        assertEquals(null, shadowOf(context).nextStartedActivity)

        // The guide's own button goes on to App info, naming the first tap as it opens.
        composeRule.onAllNodesWithText(text(R.string.action_go_to_settings)).onLast().performClick()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(context).nextStartedActivity?.action)
        assertEquals(
            context.getString(R.string.permission_battery_guide_step_first, "Battery"),
            ShadowToast.getTextOfLatestToast(),
        )
    }
}
