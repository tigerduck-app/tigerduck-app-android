// The battery row on the phones whose own battery managers Android's
// background restriction does not see (tigerduck-app-android#921).
//
// ActivityManager.isBackgroundRestricted said "not restricted" on a vivo V60
// Lite (OriginOS 6) and an OPPO Reno 11 (ColorOS 16.0.5) in every battery
// mode, while in the default mode OriginOS deleted the app's alarms about ten
// seconds after it left the foreground and ColorOS held them back by up to a
// minute and a half. Their own "allow background" choice puts the app on the
// battery-optimization whitelist, though, so the row reads that there.

package org.ntust.app.tigerduck.notification

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SystemPermissionsVendorBatteryTest {

    private lateinit var context: Application
    private lateinit var systemPermissions: SystemPermissions

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context).checkActivities(true)
        systemPermissions = SystemPermissions(context)
    }

    private fun skin(vendor: String) =
        DeviceSkin(36, vendor, vendor, oneUiVersion = null, hyperOsVersion = null, vivoOverseas = vendor == "vivo")

    private fun restrictBackground(restricted: Boolean) {
        shadowOf(context.getSystemService(ActivityManager::class.java)).setBackgroundRestricted(restricted)
    }

    private fun whitelist(on: Boolean) {
        shadowOf(context.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(context.packageName, on)
    }

    private fun battery() = systemPermissions.state(AppPermission.BATTERY_OPTIMIZATION)

    @Test
    fun `on vivo the row is off, with vivo's advice, until vivo's own switch allows the app`() {
        systemPermissions.deviceSkin = { skin("vivo") }
        restrictBackground(false)

        whitelist(false)
        assertFalse(battery().granted)
        assertEquals(R.string.permission_battery_optimization_description_vivo, battery().vendorAdvice)

        whitelist(true)
        assertTrue(battery().granted)
        assertNull(battery().vendorAdvice)
    }

    @Test
    fun `on OPPO, OnePlus and realme the row follows their switch, with their advice`() {
        for (vendor in listOf("OPPO", "OnePlus", "realme")) {
            systemPermissions.deviceSkin = { skin(vendor) }
            restrictBackground(false)

            whitelist(false)
            assertFalse(vendor, battery().granted)
            assertEquals(vendor, R.string.permission_battery_optimization_description_oplus, battery().vendorAdvice)

            whitelist(true)
            assertTrue(vendor, battery().granted)
        }
    }

    @Test
    fun `Android's own restriction turns the row off on every phone`() {
        whitelist(true)
        restrictBackground(true)
        for (vendor in listOf("vivo", "OPPO", "samsung")) {
            systemPermissions.deviceSkin = { skin(vendor) }
            assertFalse(vendor, battery().granted)
        }
    }

    @Test
    fun `elsewhere the whitelist is not needed, and no row has vendor advice`() {
        systemPermissions.deviceSkin = { skin("samsung") }
        restrictBackground(false)
        whitelist(false)
        assertTrue(battery().granted)
        assertNull(battery().vendorAdvice)

        systemPermissions.deviceSkin = { skin("vivo") }
        for (p in AppPermission.entries - AppPermission.BATTERY_OPTIMIZATION) {
            assertNull(p.name, systemPermissions.state(p).vendorAdvice)
        }
    }

    @Test
    fun `on vivo and OPPO the row opens App info with its battery row highlighted`() {
        for (vendor in listOf("vivo", "OPPO")) {
            systemPermissions.deviceSkin = { skin(vendor) }
            handled(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            handled(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)

            systemPermissions.openSettings(AppPermission.BATTERY_OPTIMIZATION)

            val started = shadowOf(context).nextStartedActivity
            assertEquals(vendor, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started?.action)
            assertEquals(vendor, "battery", started?.getStringExtra(":settings:fragment_args_key"))
        }
    }

    @Test
    fun `elsewhere the row still opens the battery optimization list`() {
        systemPermissions.deviceSkin = { skin("samsung") }
        handled(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        handled(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)

        systemPermissions.openSettings(AppPermission.BATTERY_OPTIMIZATION)

        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, shadowOf(context).nextStartedActivity?.action)
    }

    /** Gives [action] a settings activity to resolve to. */
    private fun handled(action: String) {
        val settings = ComponentName("com.android.settings", "com.android.settings.Settings")
        val packages = shadowOf(context.packageManager)
        packages.addActivityIfNotPresent(settings)
        packages.addIntentFilterForActivity(
            settings,
            IntentFilter(action).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                if (action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) addDataScheme("package")
            },
        )
    }
}
