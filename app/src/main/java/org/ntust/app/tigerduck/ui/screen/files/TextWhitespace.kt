package org.ntust.app.tigerduck.ui.screen.files

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.min

/**
 * A dot for each space and an arrow for each tab of a row, each in the room the character takes,
 * [widest] at the most: drawn with the text rather than in it, so a copy holds the file's own
 * characters alone (tigerduck-app#1350).
 */
internal fun Modifier.whitespaceBehind(layout: () -> TextLayoutResult?, color: Color, widest: Float): Modifier = drawWithCache {
    // Found once for a layout: a row may hold two thousand of them.
    val marks = Path()
    layout()?.let { text ->
        text.layoutInput.text.text.forEachIndexed { at, c ->
            if (c != '\t' && c.category != CharCategory.SPACE_SEPARATOR) return@forEachIndexed
            val room = text.getBoundingBox(at)
            // A space a line broke at is as wide as what is left of the line.
            if (room.width <= widest + 1) marks.mark(room, isTab = c == '\t')
        }
    }
    val stroke = Stroke(layout()?.let { it.getLineBottom(0) * 0.11f } ?: 1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    onDrawBehind { drawPath(marks, color, style = stroke) }
}

private fun Path.mark(room: Rect, isTab: Boolean) {
    val middle = room.center
    if (!isTab) {
        // A line of next to no length, which its round ends make a dot.
        moveTo(middle.x, middle.y)
        lineTo(middle.x + 0.01f, middle.y)
        return
    }
    val inset = min(room.height * 0.7f, room.width) / 4
    val tip = room.right - inset
    moveTo(room.left + inset, middle.y)
    lineTo(tip, middle.y)
    moveTo(tip - inset, middle.y - inset)
    lineTo(tip, middle.y)
    lineTo(tip - inset, middle.y + inset)
}
