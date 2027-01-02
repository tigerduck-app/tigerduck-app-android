package org.ntust.app.tigerduck.ui.component

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.ntust.app.tigerduck.data.sharing.ClassTableShareQrCode
import kotlin.math.max
import kotlin.math.roundToInt

/** A QR code with joined, rounded modules on a white card, as iOS draws it (RoundedQRCode.swift). */
internal class RoundedQrCode private constructor(
    private val symbol: BitMatrix,
    /** Where the symbol starts in [symbol], past its margin. */
    private val left: Int,
    private val top: Int,
    /** The modules of a side. */
    private val count: Int,
    /** The modules of a side left out in the middle. */
    private val hole: Int,
) {
    /** The side of what fits in the empty middle of a card [cardSide] wide, half a module around it. */
    fun middleSide(cardSide: Float): Float = codeSide(cardSide) / count * max(0, hole - 1)

    /** The code on white with its light margin, [side] pixels square; its corners are the page's to clip. */
    fun card(side: Int): Bitmap = createBitmap(side, side, Bitmap.Config.RGB_565).also { draw(Canvas(it), 0f, 0f, side.toFloat()) }

    /** Draws the card [side] wide with its top left corner at [x], [y]. */
    fun draw(canvas: Canvas, x: Float, y: Float, side: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRect(x, y, x + side, y + side, paint)
        val code = codeSide(side)
        val margin = (side - code) / 2
        paint.color = Color.BLACK
        canvas.withTranslation(x + margin, y + margin) { drawPath(path(code), paint) }
    }

    private fun path(side: Float): Path {
        val unit = side / count
        val path = Path()
        for (row in 0 until count) for (column in 0 until count) {
            if (isDark(row, column)) path.addModule(row, column, unit)
        }
        for ((row, column) in listOf(0 to 0, 0 to count - FINDER, count - FINDER to 0)) {
            path.addFinder(column * unit, row * unit, unit)
        }
        return path
    }

    /** A dark module, round at each corner no dark neighbor joins. */
    private fun Path.addModule(row: Int, column: Int, unit: Float) {
        val up = isDark(row - 1, column)
        val down = isDark(row + 1, column)
        val left = isDark(row, column - 1)
        val right = isDark(row, column + 1)
        fun radius(joined: Boolean) = if (joined) 0f else unit / 2
        val corners = listOf(radius(up || left), radius(up || right), radius(down || right), radius(down || left))
        addRoundRect(
            // The sliver over the module's edge closes the hairline between two joined ones.
            RectF(column * unit, row * unit, (column + 1) * unit + OVERLAP, (row + 1) * unit + OVERLAP),
            FloatArray(8) { corners[it / 2] }, Path.Direction.CW,
        )
    }

    /** A finder pattern with its top left corner at [x], [y]: a rounded ring around a rounded square. */
    private fun Path.addFinder(x: Float, y: Float, unit: Float) {
        fun square(inset: Int, radius: Float, direction: Path.Direction) {
            val side = FINDER - inset
            addRoundRect(x + inset * unit, y + inset * unit, x + side * unit, y + side * unit, radius * unit, radius * unit, direction)
        }
        square(0, 2.4f, Path.Direction.CW)
        // The other way around, which leaves it out of the ring.
        square(1, 1.4f, Path.Direction.CCW)
        square(2, 0.95f, Path.Direction.CW)
    }

    private fun isDark(row: Int, column: Int): Boolean {
        val middle = (count - hole) / 2 until (count + hole) / 2
        return row in 0 until count && column in 0 until count && symbol[left + column, top + row] &&
            !isFinder(row, column) && !(row in middle && column in middle)
    }

    private fun isFinder(row: Int, column: Int): Boolean {
        val nearTop = row < FINDER
        val nearLeft = column < FINDER
        return (nearTop && (nearLeft || column >= count - FINDER)) || (nearLeft && row >= count - FINDER)
    }

    companion object {
        /** The card's light margin on each side, as a share of the code's side. */
        const val MARGIN_SHARE = 0.127f

        /** The card's corners: 17% of the code's side. */
        val CardShape = RoundedCornerShape(percent = 14)

        private const val FINDER = 7
        private const val OVERLAP = 0.15f

        private fun codeSide(cardSide: Float) = cardSide / (1 + 2 * MARGIN_SHARE)

        /** [text] as a code, [emptyMiddle] of its side left out in the middle; null for a text no code can hold. */
        fun of(text: String, level: ErrorCorrectionLevel = ErrorCorrectionLevel.M, emptyMiddle: Float = 0f): RoundedQrCode? {
            val symbol = ClassTableShareQrCode.matrix(text, level) ?: return null
            val (left, top, count) = symbol.enclosingRectangle ?: return null
            // Odd, as every code's side is, so the middle is the code's own.
            val hole = if (emptyMiddle > 0) (count * emptyMiddle).roundToInt() or 1 else 0
            return RoundedQrCode(symbol, left, top, count, hole)
        }
    }
}
