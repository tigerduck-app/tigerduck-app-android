package org.ntust.app.tigerduck.ui.theme

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppSystemBarsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** Whether the status and navigation bars' icons are dark, as over a light page. */
    private fun darkIcons(): Pair<Boolean, Boolean> = compose.runOnIdle {
        val window = compose.activity.window
        WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars to isAppearanceLightNavigationBars }
    }

    private fun followsTheApp() {
        var dark by mutableStateOf(true)
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
        compose.setContent { AppSystemBars(dark) }
        assertEquals("light icons on the dark theme", false to false, darkIcons())

        dark = false
        assertEquals("dark icons on the light theme", true to true, darkIcons())
    }

    @Test
    @Config(qualifiers = "notnight")
    fun `the bars follow the app's theme on a light phone`() = followsTheApp()

    @Test
    @Config(qualifiers = "night")
    fun `the bars follow the app's theme on a dark phone`() = followsTheApp()
}
