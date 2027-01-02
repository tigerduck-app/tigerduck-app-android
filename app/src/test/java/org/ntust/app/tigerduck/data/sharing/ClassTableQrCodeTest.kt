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

/** The share code's QR code: level M, unless another level is asked for, as the pairing code does. */
class ClassTableQrCodeTest {

    @Test
    fun `the share code keeps level M by default`() {
        val text = "HTTPS://SHARE.TIGERDUCK.APP/CLASSTABLE/ABC"
        val side = ClassTableShareQrCode.matrix(text)!!.width * SCALE
        val pixels = pixels(ClassTableShareQrCode.matrix(text)!!)
        val result = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels))))
        assertEquals("M", result.resultMetadata[ResultMetadataType.ERROR_CORRECTION_LEVEL])
        assertEquals(
            "H",
            ClassTableShareQrCode.matrix(text, ErrorCorrectionLevel.H)!!.let { matrix ->
                val big = matrix.width * SCALE
                QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(big, big, pixels(matrix)))))
                    .resultMetadata[ResultMetadataType.ERROR_CORRECTION_LEVEL]
            },
        )
    }

    /** [matrix] as a picture of [SCALE] pixels a module. */
    private fun pixels(matrix: BitMatrix): IntArray {
        val side = matrix.width * SCALE
        return IntArray(side * side) { i -> if (matrix[i % side / SCALE, i / side / SCALE]) BLACK else WHITE }
    }

    private companion object {
        const val SCALE = 4
        const val BLACK = 0xFF000000.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
    }
}
