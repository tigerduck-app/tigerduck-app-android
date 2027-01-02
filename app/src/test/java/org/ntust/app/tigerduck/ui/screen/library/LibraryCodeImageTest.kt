package org.ntust.app.tigerduck.ui.screen.library

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.QrCodeImageReader
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The library's code as the page draws it, read back from the screen by the app's own QR reader. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryCodeImageTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** 160 dp is the least the page gives the code, and a screen of 160 dpi the coarsest. */
    @Test
    @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun `the code reads back at the smallest size the page shows it, in dark mode`() = readsBack(160)

    @Test
    @Config(qualifiers = "w411dp-h900dp-420dpi")
    fun `the code reads back on a phone`() = readsBack(331)

    /** The whole screen as a scanner sees it: the dark page around the card, whose own margin is all the light the code has. */
    private fun readsBack(sideDp: Int) {
        val payload = "0123456789abcdef0123456789abcdef"
        composeRule.setContent {
            MaterialTheme(darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Box(contentAlignment = Alignment.Center) { Box(Modifier.size(sideDp.dp)) { LibraryCodeImage(libraryCode(payload)) } }
                }
            }
        }
        val drawn = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val pixels = IntArray(drawn.width * drawn.height).also { drawn.getPixels(it, 0, drawn.width, 0, 0, drawn.width, drawn.height) }
        val code = composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.library_qr_content_description)).fetchSemanticsNode().boundsInRoot
        val beside = drawn.getPixel(code.left.toInt() - 4, code.center.y.toInt())
        assertTrue("the page is dark up to the card: ${"%08x".format(beside)}", Color(beside).luminance() < 0.05f)

        assertEquals(listOf(payload), QrCodeImageReader.read(pixels, drawn.width, drawn.height))
    }
}
