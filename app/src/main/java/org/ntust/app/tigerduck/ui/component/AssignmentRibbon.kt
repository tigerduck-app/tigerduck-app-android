package org.ntust.app.tigerduck.ui.component

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The corner an assignment's row says its state with, as iOS's `AssignmentRibbon`
 * (tigerduck-app#1366). TalkBack reads the state in words instead ([spokenWords]).
 */
internal data class AssignmentRibbon(val tone: Tone, val isStriped: Boolean = false, val hasStar: Boolean = false) {
    /** Done, handed in late, or past due and not handed in: on a light page, and on a dark one. */
    enum class Tone(private val light: Color, private val dark: Color) {
        DONE(Color(0xFF7CC49A), Color(0xFF5FA97F)),
        LATE(Color(0xFFF2BE5C), Color(0xFFD6A347)),
        OVERDUE(Color(0xFFE88B82), Color(0xFFCF7067));

        fun color(isDark: Boolean): Color = if (isDark) dark else light
    }

    companion object {
        /** None for an open assignment, unless it is [isGraded] already. */
        fun of(state: AssignmentRowState, isGraded: Boolean): AssignmentRibbon? = when (state) {
            AssignmentRowState.SUBMITTED -> Tone.DONE
            AssignmentRowState.SUBMITTED_LATE -> Tone.LATE
            AssignmentRowState.OVERDUE, AssignmentRowState.CLOSED -> Tone.OVERDUE
            AssignmentRowState.IGNORED, AssignmentRowState.COURSE_IGNORED -> Tone.DONE
            AssignmentRowState.OPEN -> Tone.DONE.takeIf { isGraded }
        }?.let { AssignmentRibbon(it, isStriped = state.isIgnored, hasStar = isGraded) }
    }
}

/** Draws [ribbon] over the row's top corner, at its end. */
internal fun Modifier.assignmentRibbon(ribbon: AssignmentRibbon?, isDark: Boolean): Modifier =
    if (ribbon == null) this else drawWithContent {
        drawContent()
        scale(scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, scaleY = 1f) { drawRibbon(ribbon, ribbon.tone.color(isDark)) }
    }

private val SIDE = 26.dp
private val STRIPE_STEP = 6.dp
private val STRIPE_WIDTH = 2.4.dp
private val STAR_RADIUS = 4.5.dp

private fun DrawScope.drawRibbon(ribbon: AssignmentRibbon, color: Color) {
    val side = SIDE.toPx()
    val left = size.width - side
    val triangle = Path().apply {
        moveTo(left, 0f)
        lineTo(size.width, 0f)
        lineTo(size.width, side)
        close()
    }
    drawPath(triangle, color, alpha = if (ribbon.isStriped) 0.25f else 1f)
    if (ribbon.isStriped) {
        clipPath(triangle) {
            var x = -side
            while (x < side) {
                drawLine(color, Offset(left + x, side), Offset(left + x + side, 0f), STRIPE_WIDTH.toPx())
                x += STRIPE_STEP.toPx()
            }
        }
    }
    if (ribbon.hasStar) drawPath(star(Offset(left + side * 2 / 3, side / 3), STAR_RADIUS.toPx()), Color.White)
}

/** A five-pointed star around [center], its points [radius] away. */
private fun star(center: Offset, radius: Float) = Path().apply {
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) radius else radius * 0.45f
        val angle = -PI / 2 + i * PI / 5
        val x = center.x + r * cos(angle).toFloat()
        val y = center.y + r * sin(angle).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
