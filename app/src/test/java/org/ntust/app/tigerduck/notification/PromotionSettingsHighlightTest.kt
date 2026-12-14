// Pins the switch the chip row points at on ColorOS.
//
// There the promotion settings action opens the app's whole notification
// page, and the switch the chip needs, "Show Live Updates on Live Alerts",
// ships off among the others. The page highlights a row named by Settings'
// fragment_args_key extra, as it does for a search result, so the intent
// names that row. live-updates-compat builds the intents; this pins that the
// row hands them this phone's skin.

package org.ntust.app.tigerduck.notification

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import app.tigerduck.liveupdates.DeviceSkin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// API 36: below it the chip row has no settings page to open at all.
@Config(application = Application::class, sdk = [Build.VERSION_CODES.BAKLAVA])
class PromotionSettingsHighlightTest {

    private lateinit var context: Application
    private lateinit var systemPermissions: SystemPermissions

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context).checkActivities(true)
        systemPermissions = SystemPermissions(context)
    }

    private fun on(manufacturer: String) {
        systemPermissions.deviceSkin = {
            DeviceSkin(
                sdkInt = 36,
                manufacturer = manufacturer,
                brand = manufacturer,
                oneUiVersion = null,
                hyperOsVersion = null,
                vivoOverseas = false,
            )
        }
    }

    private fun chipRowIntent() = systemPermissions.settingsIntent(AppPermission.PROMOTED_NOTIFICATIONS)

    @Test
    fun `ColorOS gets the Live Alerts switch highlighted`() {
        // OPPO Reno11 5G, ColorOS 16.0.5: com.oplus.notificationmanager's
        // AppNotificationSettingsFragmentNorm, PreferenceKey.SHOWN_AS_LIVE_ALERT.
        for (vendor in listOf("OPPO", "OnePlus", "realme")) {
            on(vendor)
            assertEquals(vendor, "shown_as_live_alert_enable_key", chipRowIntent()?.getStringExtra(FRAGMENT_ARG_KEY))
        }
    }

    @Test
    fun `other skins get the plain promotion page`() {
        for (vendor in listOf("Google", "samsung", "Xiaomi", "HONOR", "vivo")) {
            on(vendor)
            assertFalse(vendor, chipRowIntent()?.hasExtra(FRAGMENT_ARG_KEY) ?: true)
        }
    }

    @Test
    fun `the intent still names the action and the app`() {
        on("OPPO")
        val intent = chipRowIntent()
        assertEquals(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS, intent?.action)
        assertEquals(context.packageName, intent?.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun `a phone with no chip has no page to send the row to`() {
        systemPermissions.deviceSkin = { DeviceSkin(36, "samsung", "samsung", oneUiVersion = 80000, hyperOsVersion = null, vivoOverseas = false) }
        assertNull("One UI 8.0 promotes nothing", chipRowIntent())
    }

    @Test
    fun `the fallback to the notification page keeps the highlight`() {
        // The page ColorOS falls back to is the one the switch is on.
        val settings = ComponentName("com.android.settings", "com.android.settings.Settings")
        shadowOf(context.packageManager).addActivityIfNotPresent(settings)
        shadowOf(context.packageManager).addIntentFilterForActivity(
            settings,
            IntentFilter(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply { addCategory(Intent.CATEGORY_DEFAULT) },
        )
        on("OPPO")

        systemPermissions.openSettings(AppPermission.PROMOTED_NOTIFICATIONS)

        val started = shadowOf(context).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started?.action)
        assertEquals(context.packageName, started?.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertEquals("shown_as_live_alert_enable_key", started?.getStringExtra(FRAGMENT_ARG_KEY))
    }

    private companion object {
        const val FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
    }
}
