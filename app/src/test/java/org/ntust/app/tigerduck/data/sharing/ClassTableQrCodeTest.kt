package org.ntust.app.tigerduck.data.sharing

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalQrCode

/**
 * The pairing code's QR code: level H, as iOS draws it (PenPalCodeSheet.swift:9-12), so the app's
 * icon may cover its center and it still reads back as the link.
 */
class ClassTableQrCodeTest {

    private val link = "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/0123456789ABCDEFGHJKMNPQRS"

    @Test
    fun `the pairing code is drawn at level H, and reads back as its link with the center 22 percent covered`() {
        val matrix = PenPalQrCode.matrix(link)!!
        val pixels = covered(matrix, share = 0.22)

        val side = matrix.width * SCALE
        assertEquals(listOf(link), QrCodeImageReader.read(pixels, side, side))
        val result = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels))))
        assertEquals(link, result.text)
        assertEquals("H", result.resultMetadata[ResultMetadataType.ERROR_CORRECTION_LEVEL])
    }

    @Test
    fun `the share code keeps level M by default`() {
        val text = "HTTPS://SHARE.TIGERDUCK.APP/CLASSTABLE/ABC"
        val side = ClassTableShareQrCode.matrix(text)!!.width * SCALE
        val pixels = covered(ClassTableShareQrCode.matrix(text)!!, share = 0.0)
        val result = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels))))
        assertEquals("M", result.resultMetadata[ResultMetadataType.ERROR_CORRECTION_LEVEL])
        assertEquals(
            "H",
            ClassTableShareQrCode.matrix(text, ErrorCorrectionLevel.H)!!.let { matrix ->
                val big = matrix.width * SCALE
                QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(big, big, covered(matrix, 0.0)))))
                    .resultMetadata[ResultMetadataType.ERROR_CORRECTION_LEVEL]
            },
        )
    }

    /**
     * [matrix] as a picture of [SCALE] pixels a module, the middle square of [share] of its side
     * white, as the sheet lays the icon and its white backing over it.
     */
    private fun covered(matrix: BitMatrix, share: Double): IntArray {
        val side = matrix.width * SCALE
        val hole = (side * share).toInt()
        val from = (side - hole) / 2
        val until = from + hole
        return IntArray(side * side) { i ->
            val x = i % side
            val y = i / side
            val inHole = x in from until until && y in from until until
            if (!inHole && matrix[x / SCALE, y / SCALE]) BLACK else WHITE
        }
    }

    private companion object {
        const val SCALE = 4
        const val BLACK = 0xFF000000.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
    }
}
