package org.ntust.app.tigerduck.ui.component

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.sharing.ClassTableShareQrCode
import org.ntust.app.tigerduck.data.sharing.QrCodeImageReader
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/** The rounded code reads back at every size a page shows it, and keeps what a scanner needs. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RoundedQrCodeTest {

    private val payloads = listOf("B11300000", "https://example.com/0123456789abcdef", "a".repeat(64))

    @Test
    fun `a card reads back at level M, from the smallest the library page shows it up`() {
        for (payload in payloads) for (side in listOf(160, 240, 480, 1024)) {
            val card = RoundedQrCode.of(payload)!!.card(side)

            assertEquals("$payload at $side", listOf(payload), QrCodeImageReader.read(card.argb(), side, side))
            assertEquals("M", card.readLevel())
        }
    }

    @Test
    fun `every module keeps its color in its middle, but the finders' rounded corners`() {
        val payload = payloads[1]
        val side = 1024
        val card = RoundedQrCode.of(payload)!!.card(side)
        val symbol = ClassTableShareQrCode.matrix(payload, ErrorCorrectionLevel.M)!!
        val (left, top, count) = symbol.enclosingRectangle
        val unit = side / (1 + 2 * RoundedQrCode.MARGIN_SHARE) / count
        val margin = (side - count * unit) / 2
        fun at(module: Float) = (margin + module * unit).toInt()

        val finders = setOf(0 to 0, 0 to count - 7, count - 7 to 0)
        val rounded = finders.flatMap { (row, column) -> listOf(0, 6).flatMap { y -> listOf(0, 6).map { x -> row + y to column + x } } }
        for (row in 0 until count) for (column in 0 until count) {
            val isDark = symbol[left + column, top + row] && (row to column) !in rounded
            val expected = if (isDark) Color.BLACK else Color.WHITE
            assertEquals("row $row column $column", expected, card.getPixel(at(column + 0.5f), at(row + 0.5f)))
        }
    }

    @Test
    fun `a module with no neighbor is a dot, and joined ones keep their shared edge whole`() {
        val payload = payloads[1]
        val side = 1024
        val card = RoundedQrCode.of(payload)!!.card(side)
        val symbol = ClassTableShareQrCode.matrix(payload, ErrorCorrectionLevel.M)!!
        val (left, top, count) = symbol.enclosingRectangle
        val unit = side / (1 + 2 * RoundedQrCode.MARGIN_SHARE) / count
        val margin = (side - count * unit) / 2
        fun at(module: Float) = (margin + module * unit).toInt()
        fun isDark(row: Int, column: Int) = row in 0 until count && column in 0 until count && symbol[left + column, top + row]
        // Between the top two finders, where no finder is rounded another way.
        val places = (0 until count).flatMap { row -> (8 until count - 8).map { row to it } }.filter { (row, column) -> isDark(row, column) }

        val (row, column) = places.first { (row, column) ->
            listOf(row - 1 to column, row + 1 to column, row to column - 1, row to column + 1).none { isDark(it.first, it.second) }
        }
        for (x in listOf(0.06f, 0.94f)) for (y in listOf(0.06f, 0.94f)) {
            assertEquals(Color.WHITE, card.getPixel(at(column + x), at(row + y)))
        }
        for ((y, x) in places.filter { isDark(it.first, it.second + 1) }) {
            for (pixel in at(x + 0.9f)..at(x + 1.1f)) assertEquals(Color.BLACK, card.getPixel(pixel, at(y + 0.5f)))
        }
    }

    /** iOS's card keeps 12.7% of the code's side light on each side of it (RoundedQRCode.cardMargin). */
    @Test
    fun `the light margin is the iPhone's, and more than two modules of the smallest code`() {
        val side = 1024
        val card = RoundedQrCode.of("B11300000")!!.card(side)
        val dark = (0 until side).filter { x -> (0 until side).any { y -> card.getPixel(x, y) != Color.WHITE } }

        assertEquals((side * 0.127f / 1.254f).roundToInt().toFloat(), dark.first().toFloat(), 1.5f)
        assertEquals(dark.first().toFloat(), (side - 1 - dark.last()).toFloat(), 2f)
        assertTrue(dark.first() > 2 * (side / 1.254f / 21))
    }

    @Test
    fun `a code with an empty middle at level H reads back, and leaves the middle white`() {
        val link = "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/0123456789ABCDEFGHJKMNPQRS"
        for (side in listOf(180, 360, 1000)) {
            val code = RoundedQrCode.of(link, ErrorCorrectionLevel.H, emptyMiddle = 0.24f)!!
            val card = code.card(side)

            assertEquals("at $side", listOf(link), QrCodeImageReader.read(card.argb(), side, side))
            assertEquals("H", card.readLevel())
            val half = (code.middleSide(side.toFloat()) / 2).toInt()
            assertTrue("$half at $side", half > side / 13)
            for (x in side / 2 - half..side / 2 + half) for (y in side / 2 - half..side / 2 + half) {
                assertEquals(Color.WHITE, card.getPixel(x, y))
            }
        }
    }

    @Test
    fun `a text no code can hold gives none`() {
        assertEquals(null, RoundedQrCode.of("a".repeat(5000)))
    }

    private fun Bitmap.argb() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

    private fun Bitmap.readLevel(): Any? =
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, argb()))))
            .resultMetadata[ResultMetadataType.ERROR_CORRECTION_LEVEL]
}
