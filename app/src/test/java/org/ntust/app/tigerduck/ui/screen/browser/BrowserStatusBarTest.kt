package org.ntust.app.tigerduck.ui.screen.browser

import android.app.Application
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.browser.BrowserAppearance
import org.ntust.app.tigerduck.browser.BrowserColors
import org.ntust.app.tigerduck.ui.theme.DarkColorScheme
import org.ntust.app.tigerduck.ui.theme.LightColorScheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The strip under the status bar (tigerduck-app-android#929). On the iPhone, with the address bar
 * at the bottom, it showed the app's background over a page of another scheme. Here the address
 * bar is always at the top: the strip is the top bar's own color, and the status bar's icons follow
 * the bars, so the browser's Appearance, as the iPhone's now do.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class BrowserStatusBarTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Paints its whole canvas [color], as a page of that color does. */
    private class Page(context: Context, private val color: Int) : View(context) {
        override fun onDraw(canvas: Canvas) = canvas.drawColor(color)
    }

    private val density get() = rule.activity.resources.displayMetrics.density

    /** The browser screen in [dark] bars over a page painted [page], with a status bar [STATUS_BAR_DP] tall. */
    private fun show(dark: Boolean, page: Int): Page {
        lateinit var shown: Page
        val state = BrowserPageState().apply { url = "https://stuinfosys.ntust.edu.tw/JudgeCourseServ/"; title = "Course evaluation" }
        rule.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                InAppBrowserScreen(state, BrowserAppearance.AUTO, emptyList(), BrowserActions()) { modifier ->
                    AndroidView(factory = { Page(it, page).also { view -> shown = view } }, modifier = modifier)
                }
            }
        }
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (STATUS_BAR_DP * density).toInt(), 0, 0))
            .build()
        val content = rule.activity.findViewById<View>(android.R.id.content)
        rule.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(content, insets) }
        rule.waitForIdle()
        return shown
    }

    /** Checks the strip under the status bar against the top bar's color and the page's. */
    private fun assertStripIsTheTopBars(bars: Int, page: View, pageColor: Int) {
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        // Off the address and its icons: the room the top bar leaves at its end.
        val x = image.width - (6 * density).toInt()
        val strip = image.getPixel(x, (STATUS_BAR_DP / 2 * density).toInt())
        val topBar = image.getPixel(x, ((STATUS_BAR_DP + BrowserChromeCollapse.TOP_BAR_DP / 2) * density).toInt())
        assertEquals("the top bar's own color", bars, topBar)
        assertEquals("the strip under the status bar is the top bar's", bars, strip)
        assertTrue("the strip is not the page's", strip != pageColor)
        val top = IntArray(2).also(page::getLocationInWindow)[1]
        assertTrue("the page starts below the top bar, at $top", top >= ((STATUS_BAR_DP + BrowserChromeCollapse.TOP_BAR_DP) * density).toInt())
    }

    @Test
    fun `over a light page, dark bars reach under the status bar`() {
        val page = show(dark = true, page = Color.WHITE)

        assertStripIsTheTopBars(darkColorScheme().surface.toArgb(), page, Color.WHITE)
    }

    @Test
    fun `over a dark page, light bars reach under the status bar`() {
        val page = show(dark = false, page = Color.BLACK)

        assertStripIsTheTopBars(lightColorScheme().surface.toArgb(), page, Color.BLACK)
    }

    /** The browser's window painted for [appearance] over a page dark or light as [pageDark] says. */
    private fun painted(appearance: BrowserAppearance, pageDark: Boolean?): Window {
        rule.runOnUiThread { rule.activity.paintBrowserWindow(BrowserColors.barsDark(appearance, pageDark)) }
        return rule.activity.window
    }

    /** Dark icons, for a light status bar. */
    private fun Window.darkIcons(): Boolean = WindowCompat.getInsetsController(this, decorView).isAppearanceLightStatusBars

    @Test
    fun `in Automatic the status bar's icons follow the page, light over a dark one and dark over a light one`() {
        assertFalse(painted(BrowserAppearance.AUTO, pageDark = true).darkIcons())
        assertTrue(painted(BrowserAppearance.AUTO, pageDark = false).darkIcons())
        // Until the page is known, as the bars: most pages the browser opens are light.
        assertTrue(painted(BrowserAppearance.AUTO, pageDark = null).darkIcons())
    }

    @Test
    fun `in Light the status bar's icons are dark, over a page dark of its own too`() {
        assertTrue(painted(BrowserAppearance.LIGHT, pageDark = true).darkIcons())
    }

    @Test
    fun `in Dark the status bar's icons are light, over a page light of its own too`() {
        assertFalse(painted(BrowserAppearance.DARK, pageDark = false).darkIcons())
    }

    @Test
    fun `the window behind Compose is the bars' own surface`() {
        assertEquals(DarkColorScheme.surface.toArgb(), (painted(BrowserAppearance.DARK, null).decorView.background as ColorDrawable).color)
        assertEquals(LightColorScheme.surface.toArgb(), (painted(BrowserAppearance.LIGHT, null).decorView.background as ColorDrawable).color)
    }

    private companion object {
        const val STATUS_BAR_DP = 24
    }
}
