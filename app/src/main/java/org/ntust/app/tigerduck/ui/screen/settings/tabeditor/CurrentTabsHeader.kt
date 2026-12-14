package org.ntust.app.tigerduck.ui.screen.settings.tabeditor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.FlashHighlight
import org.ntust.app.tigerduck.ui.component.SectionHeader

/** The room under the title the arrow curves down through. */
private val ARROW_ROOM = 22.dp

/** [SectionHeader]'s own padding, which places its title. */
private val TITLE_START = 16.dp
private val TITLE_TOP = 4.dp

private const val ARROW_DRAW_MS = 700
private const val ARROW_DELAY_MS = 150

/**
 * The bar's title, with a curved arrow from it down to the middle of the bar below: the bar is
 * the target, as the example shows. The arrow draws itself in as the editor opens, unless the
 * system plays no animations.
 */
@Composable
internal fun CurrentTabsHeader() {
    val title = stringResource(R.string.tab_editor_section_current_tabs)
    val style = MaterialTheme.typography.titleMedium
    val measurer = rememberTextMeasurer()
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
    val context = LocalContext.current
    val drawn = remember { Animatable(if (FlashHighlight.animationsOn(context)) 0f else 1f) }
    LaunchedEffect(Unit) {
        drawn.animateTo(1f, tween(ARROW_DRAW_MS, delayMillis = ARROW_DELAY_MS, easing = FastOutSlowInEasing))
    }
    Column(
        Modifier.fillMaxWidth().drawBehind {
            val text = measurer.measure(title, style)
            val top = TITLE_TOP.toPx()
            val (start, end) = arrowEnds(
                titleEnd = TITLE_START.toPx() + text.size.width,
                titleMidY = top + text.size.height / 2f,
                titleBottom = top + text.size.height,
                width = size.width,
                bottom = size.height - 2.dp.toPx(),
                gap = 8.dp.toPx(),
            )
            val rtl = layoutDirection == LayoutDirection.Rtl
            curvedArrow(start.mirroredIf(rtl, size.width), end.mirroredIf(rtl, size.width), drawn.value, color)
        },
    ) {
        SectionHeader(title = title)
        Spacer(Modifier.height(ARROW_ROOM))
    }
}

private fun Offset.mirroredIf(rtl: Boolean, width: Float) = if (rtl) Offset(width - x, y) else this

/**
 * A curve from [start] bending down into [end], drawn [fraction] of its length, with a head
 * pointing straight down once it is all drawn.
 */
private fun DrawScope.curvedArrow(start: Offset, end: Offset, fraction: Float, color: Color) {
    val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
    val curve = Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(end.x, start.y, end.x, end.y)
    }
    val measure = PathMeasure().apply { setPath(curve, false) }
    val part = Path()
    measure.getSegment(0f, measure.length * fraction, part, true)
    drawPath(part, color, style = stroke)
    if (fraction < 1f) return
    val reach = 6.dp.toPx()
    val head = Path().apply {
        moveTo(end.x - reach, end.y - reach * 1.2f)
        lineTo(end.x, end.y)
        lineTo(end.x + reach, end.y - reach * 1.2f)
    }
    drawPath(head, color, style = stroke)
}
