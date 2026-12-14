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
        assertEquals(VendorAdvice(R.string.permission_battery_optimization_description_vivo, "vivo"), battery().vendorAdvice)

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
            // Each phone named by its own brand, though the three share a ROM.
            assertEquals(vendor, VendorAdvice(R.string.permission_battery_optimization_description_oplus, vendor), battery().vendorAdvice)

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

    @Test
    fun `each phone is named by its own brand`() {
        fun brandOf(manufacturer: String, brand: String) =
            DeviceSkin(36, manufacturer, brand, oneUiVersion = null, hyperOsVersion = null, vivoOverseas = true).displayBrand
        assertEquals("OPPO", brandOf("OPPO", "OPPO"))
        assertEquals("OnePlus", brandOf("OnePlus", "OnePlus"))
        assertEquals("realme", brandOf("realme", "realme"))
        assertEquals("vivo", brandOf("vivo", "vivo"))
        // iQOO phones report vivo as their manufacturer.
        assertEquals("iQOO", brandOf("vivo", "iQOO"))
        assertEquals("OnePlus", brandOf("oneplus", "oneplus"))
    }

    @Test
    fun `Live Updates are held back only where the stall was measured, and only while the switch is off`() {
        fun blocked(skin: DeviceSkin, whitelisted: Boolean): Boolean {
            systemPermissions.deviceSkin = { skin }
            restrictBackground(false)
            whitelist(whitelisted)
            return systemPermissions.liveUpdatesBlockedByBackground()
        }
        val vivo = DeviceSkin(36, "vivo", "vivo", null, null, vivoOverseas = true)
        assertTrue(blocked(vivo, whitelisted = false))
        assertFalse(blocked(vivo, whitelisted = true))
        assertTrue(blocked(skin("OPPO"), whitelisted = false))
        // Unmeasured: they get the advice, but keep their Live Updates.
        assertFalse("OnePlus", blocked(skin("OnePlus"), whitelisted = false))
        assertFalse("realme", blocked(skin("realme"), whitelisted = false))
        assertFalse("China vivo", blocked(DeviceSkin(36, "vivo", "vivo", null, null, vivoOverseas = false), whitelisted = false))
        assertFalse("Android 15", blocked(DeviceSkin(35, "OPPO", "OPPO", null, null, vivoOverseas = false), whitelisted = false))
        assertFalse("samsung", blocked(skin("samsung"), whitelisted = false))
    }

    @Test
    fun `the battery row on vivo and ColorOS comes with a guide, the others go straight to settings`() {
        restrictBackground(false)
        whitelist(false)
        for (vendor in listOf("vivo", "OPPO", "OnePlus", "realme")) {
            systemPermissions.deviceSkin = { skin(vendor) }
            val guide = systemPermissions.batteryGuide(AppPermission.BATTERY_OPTIMIZATION)
            assertEquals(vendor, vendor, guide?.brand)
            // No vendor settings apps here to read the labels from: the advice stands in.
            assertNull(vendor, guide?.steps)
            assertEquals(vendor, vendor, guide?.advice?.brand)
        }
        assertNull(systemPermissions.batteryGuide(AppPermission.EXACT_ALARM))

        systemPermissions.deviceSkin = { skin("samsung") }
        assertNull(systemPermissions.batteryGuide(AppPermission.BATTERY_OPTIMIZATION))
    }

    @Test
    fun `an allowed battery row opens its page with no guide, where it can be turned off`() {
        restrictBackground(false)
        whitelist(true)
        systemPermissions.deviceSkin = { skin("vivo") }
        assertNull(systemPermissions.batteryGuide(AppPermission.BATTERY_OPTIMIZATION))
    }

    @Test
    fun `the guide's steps are the phone's own labels, in the order they are tapped`() {
        restrictBackground(false)
        whitelist(false)
        val labels = mapOf(
            "vivo_power_usage_summary_title" to "Battery",
            "background_power_manage" to "Background power consumption management",
            "allow_background_power_consumption" to "Allow background power consumption",
            "power_management" to "Battery usage",
            "power_control_allow_15" to "Allow background activity",
        )
        systemPermissions.readSettingsLabel = { labels[it.name] }

        systemPermissions.deviceSkin = { skin("vivo") }
        assertEquals(
            listOf("Battery", "Background power consumption management", "Allow background power consumption"),
            systemPermissions.batteryGuide(AppPermission.BATTERY_OPTIMIZATION)?.steps,
        )
        systemPermissions.deviceSkin = { skin("OPPO") }
        assertEquals(
            listOf("Battery usage", "Allow background activity"),
            systemPermissions.batteryGuide(AppPermission.BATTERY_OPTIMIZATION)?.steps,
        )
    }
}
