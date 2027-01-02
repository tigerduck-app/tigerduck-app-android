package org.ntust.app.tigerduck.ui.screen.browser

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * What a control of the browser's menu shows is at Material's 38% while the control is off, its icon,
 * its label and its arrow alike. Read back from pixels, so a color passed and not drawn is seen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserOffControlsTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** The label's, and a row's icon's. */
    private val onSurface = Color(0xFF0000FF)

    /** A quick action's icon's, on its circle, and a row's arrow's. */
    private val variant = Color(0xFFFF0000)

    private fun Color.near(other: Color) =
        abs(red - other.red) < 0.05f && abs(green - other.green) < 0.05f && abs(blue - other.blue) < 0.05f

    private fun count(color: Color): Int {
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        var found = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) if (pixels[x, y].near(color)) found++
        return found
    }

    /** A circle that is not the page's color, which Material would take its content color from, yet reads as it. */
    private fun show(dark: Boolean, content: @Composable () -> Unit) {
        val page = if (dark) Color.Black else Color.White
        val circle = if (dark) Color(0xFF020202) else Color(0xFFFDFDFD)
        val scheme = (if (dark) darkColorScheme() else lightColorScheme())
            .copy(background = page, surface = page, surfaceVariant = circle, onBackground = onSurface, onSurface = onSurface, onSurfaceVariant = variant)
        composeRule.setContent {
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.size(300.dp)) { Box { content() } }
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertInk(dark: Boolean, enabled: Boolean) {
        val page = if (dark) Color.Black else Color.White
        for (color in listOf(onSurface, variant)) {
            val off = color.copy(alpha = 0.38f).compositeOver(page)
            if (enabled) assertTrue("at full strength", count(color) > 20) else {
                assertEquals("none at full strength", 0, count(color))
                assertTrue("at 38%", count(off) > 20)
            }
        }
    }

    private fun assertQuickAction(dark: Boolean, enabled: Boolean) {
        show(dark) { QuickAction(Icons.Filled.Print, "Browser", enabled = enabled, onClick = {}) }
        assertInk(dark, enabled)
    }

    private fun assertMenuRow(dark: Boolean, enabled: Boolean) {
        show(dark) { MenuRow(Icons.Filled.Print, "Print", enabled = enabled, showArrow = true) {} }
        assertInk(dark, enabled)
    }

    @Test fun `a quick action that is off is dim`() = assertQuickAction(dark = false, enabled = false)

    @Test fun `a quick action that is off is dim in the dark`() = assertQuickAction(dark = true, enabled = false)

    @Test fun `a quick action that is on is not dim`() = assertQuickAction(dark = false, enabled = true)

    @Test fun `a menu row that is off is dim, its arrow too`() = assertMenuRow(dark = false, enabled = false)

    @Test fun `a menu row that is off is dim in the dark`() = assertMenuRow(dark = true, enabled = false)

    @Test fun `a menu row that is on is not dim`() = assertMenuRow(dark = false, enabled = true)
}
