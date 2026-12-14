// The labels the battery guide shows, read from the phone's own settings apps by
// name. The names were read from a vivo V60 Lite's (OriginOS 6) and an OPPO
// Reno 11's (ColorOS 16.0.5) resource tables and matched to the pages by their
// layouts; live-updates-compat keeps the same table.

package org.ntust.app.tigerduck.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VendorSettingsStepsTest {

    private fun skin(manufacturer: String) =
        DeviceSkin(36, manufacturer, manufacturer, oneUiVersion = null, hyperOsVersion = null, vivoOverseas = false)

    @Test
    fun `vivo's path runs from App info's battery row to its allow choice`() {
        assertEquals(
            listOf(
                SettingsLabel("com.android.settings", "vivo_power_usage_summary_title"),
                SettingsLabel("com.iqoo.powersaving", "background_power_manage"),
                SettingsLabel("com.iqoo.powersaving", "allow_background_power_consumption"),
            ),
            skin("vivo").backgroundSwitchPath,
        )
    }

    @Test
    fun `the Oplus ROM's path is one page shorter`() {
        for (vendor in listOf("OPPO", "OnePlus", "realme")) {
            assertEquals(
                vendor,
                listOf(
                    SettingsLabel("com.android.settings", "power_management"),
                    SettingsLabel("com.oplus.battery", "power_control_allow_15"),
                ),
                skin(vendor).backgroundSwitchPath,
            )
        }
        assertNull(skin("samsung").backgroundSwitchPath)
    }

    @Test
    fun `every label is read, or none is shown`() {
        val path = skin("OPPO").backgroundSwitchPath!!
        val names = mapOf("power_management" to "耗電管理", "power_control_allow_15" to "完全允許背景行為")

        assertEquals(listOf("耗電管理", "完全允許背景行為"), settingsSteps(path) { names[it.name] })
        assertNull(settingsSteps(path) { if (it.name == "power_management") "耗電管理" else null })
    }
}
