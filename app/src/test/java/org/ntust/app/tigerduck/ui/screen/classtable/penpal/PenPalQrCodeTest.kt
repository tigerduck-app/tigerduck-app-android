package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.data.sharing.QrCodeImageReader
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pairing code reads back with the app's icon in its middle, on the sheet and in the saved picture. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PenPalQrCodeTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val link = "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/0123456789ABCDEFGHJKMNPQRS"

    /** What a 220 dp wide split window leaves it. */
    @Test
    fun `the sheet's code reads back in a narrow window of the coarsest screen`() {
        composeRule.setContent {
            Box(Modifier.size(180.dp)) { PenPalQrImage(PenPalQrCode.of(link)!!, AppIcon.PANDA, "code") }
        }
        val drawn = composeRule.onRoot().captureToImage().asAndroidBitmap().let { Bitmap.createBitmap(it, 0, 0, 180, 180) }

        assertEquals(listOf(link), drawn.codes())
        assertNotEquals("the icon is in the middle", android.graphics.Color.WHITE, drawn.getPixel(90, 82))
    }

    @Test
    fun `the saved picture reads back`() {
        val picture = PenPalCodePicture.draw(composeRule.activity, link, PenPalStudent("B11300000", "王小華"), AppIcon.DEFAULT)!!
        assertEquals(listOf(link), picture.codes())
    }

    private fun Bitmap.codes(): List<String> {
        val pixels = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        return QrCodeImageReader.read(pixels, width, height)
    }
}
