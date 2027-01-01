package org.ntust.app.tigerduck.ui.screen.files

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.max
import kotlin.math.min

/**
 * A dot for each space and an arrow for each tab of a row, each in the room the character takes,
 * [widest] at the most: drawn with the text rather than in it, so a copy holds the file's own
 * characters alone (tigerduck-app#1350).
 */
internal fun Modifier.whitespaceBehind(layout: () -> TextLayoutResult?, color: Color, widest: Float): Modifier = drawBehind {
    val text = layout() ?: return@drawBehind
    text.layoutInput.text.text.forEachIndexed { at, c ->
        if (c != '\t' && c.category != CharCategory.SPACE_SEPARATOR) return@forEachIndexed
        val room = text.getBoundingBox(at)
        // A space a line broke at is as wide as what is left of the line.
        if (room.width > widest + 1) return@forEachIndexed
        mark(room, isTab = c == '\t', color)
    }
}

private fun DrawScope.mark(room: Rect, isTab: Boolean, color: Color) {
    val stroke = max(1f, room.height * 0.07f)
    val middle = room.center
    if (!isTab) return drawCircle(color, stroke, middle)
    val inset = min(room.height * 0.7f, room.width) / 4
    val tip = Offset(room.right - inset, middle.y)
    drawLine(color, Offset(room.left + inset, middle.y), tip, stroke, StrokeCap.Round)
    drawLine(color, Offset(tip.x - inset, tip.y - inset), tip, stroke, StrokeCap.Round)
    drawLine(color, Offset(tip.x - inset, tip.y + inset), tip, stroke, StrokeCap.Round)
}
