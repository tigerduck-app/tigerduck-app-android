// The battery row on the phones whose own battery managers the platform's
// answer does not see (tigerduck-app-android#921).
//
// ActivityManager.isBackgroundRestricted said "not restricted" on a vivo V60
// Lite (OriginOS 6) and an OPPO Reno 11 (ColorOS 16.0.5) in their default
// battery modes, while OriginOS deleted the app's alarms about ten seconds
// after it left the foreground and ColorOS held them back by up to a minute
// and a half. So there the row cannot say "allowed"; it says what to set.

package org.ntust.app.tigerduck.notification

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun `on vivo the row gives vivo's advice where the platform says allowed`() {
        systemPermissions.deviceSkin = { skin("vivo") }
        restrictBackground(false)

        val state = systemPermissions.state(AppPermission.BATTERY_OPTIMIZATION)

        assertEquals(R.string.permission_battery_optimization_description_vivo, state.vendorAdvice)
    }

    @Test
    fun `on OPPO, OnePlus and realme the row gives their advice`() {
        for (vendor in listOf("OPPO", "OnePlus", "realme")) {
            systemPermissions.deviceSkin = { skin(vendor) }
            restrictBackground(false)

            assertEquals(
                vendor,
                R.string.permission_battery_optimization_description_oplus,
                systemPermissions.state(AppPermission.BATTERY_OPTIMIZATION).vendorAdvice,
            )
        }
    }

    @Test
    fun `a restriction the platform does see stays a plain not allowed`() {
        systemPermissions.deviceSkin = { skin("vivo") }
        restrictBackground(true)

        val state = systemPermissions.state(AppPermission.BATTERY_OPTIMIZATION)

        assertFalse(state.granted)
        assertNull(state.vendorAdvice)
    }

    @Test
    fun `elsewhere, and on the other rows, there is no vendor advice`() {
        systemPermissions.deviceSkin = { skin("samsung") }
        restrictBackground(false)
        assertNull(systemPermissions.state(AppPermission.BATTERY_OPTIMIZATION).vendorAdvice)

        systemPermissions.deviceSkin = { skin("vivo") }
        for (p in AppPermission.entries - AppPermission.BATTERY_OPTIMIZATION) {
            assertNull(p.name, systemPermissions.state(p).vendorAdvice)
        }
    }

    @Test
    fun `on OPPO the row opens the app's own page, which has Battery usage`() {
        systemPermissions.deviceSkin = { skin("OPPO") }
        handled(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        handled(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)

        systemPermissions.openSettings(AppPermission.BATTERY_OPTIMIZATION)

        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(context).nextStartedActivity?.action)
    }

    @Test
    fun `on vivo the row opens the battery list, which vivo fills with its own background power page`() {
        systemPermissions.deviceSkin = { skin("vivo") }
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
