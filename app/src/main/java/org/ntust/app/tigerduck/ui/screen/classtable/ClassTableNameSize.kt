package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil

/**
 * A class-table name's size at 1×: the iPhone's (12.32 pt), so both apps draw a course as large.
 * The user's scale (`CourseNameScale`) multiplies it.
 */
private val NAME_SIZE = 12.3.sp

/** A name's line height to its size: the iPhone's default leading for a font this size. */
private const val NAME_LINE_HEIGHT = 1.2f

/** The room or location under a name, a notch smaller, so the name keeps the weight. */
private const val HINT_TO_NAME = 0.85f

/** A hint's line height to its size. */
private const val HINT_LINE_HEIGHT = 1.2f

/** A one-period cell's inset from its row, top and bottom (see `SoloCourseCell`). */
private val CELL_INSET = 1.dp

/** The name's padding top and bottom, and the gap under the hint's line. */
private val NAME_PADDING = 2.dp

/**
 * What a one-period cell keeps around its lines: its inset top and bottom, the name's padding top
 * and bottom, and the gap under the hint, each in whole pixels as Compose rounds a padding.
 */
private fun Density.cellInsets(): Dp = (CELL_INSET.roundToPx() * 2 + NAME_PADDING.roundToPx() * 3).toDp()

internal fun classTableNameFontSize(scale: Float): TextUnit = NAME_SIZE * scale

/** The name's line height, growing with it: a fixed one let a scaled three-line name's lines overlap. */
internal fun classTableNameLineHeight(scale: Float): TextUnit = classTableNameFontSize(scale) * NAME_LINE_HEIGHT

internal fun classTableHintFontSize(scale: Float): TextUnit = classTableNameFontSize(scale) * HINT_TO_NAME

internal fun classTableHintLineHeight(scale: Float): TextUnit = classTableHintFontSize(scale) * HINT_LINE_HEIGHT

/**
 * One line as Compose lays it out, in whole pixels: it scales the font first, which a large system
 * font does unevenly, then takes the line height from it, so this works from the font's pixels.
 */
private fun Density.line(font: TextUnit, ratio: Float): Dp = ceil(font.toPx() * ratio).toDp()

/** A hint's line, as it is laid out. */
internal fun Density.classTableHintLine(scale: Float): Dp = line(classTableHintFontSize(scale), HINT_LINE_HEIGHT)

/**
 * The height a period's row needs for two lines of name and one of hint at [scale], with the
 * cell's insets: under the row's 52 dp at 1×, and more as the user asks for larger names, which
 * the row then grows to.
 */
internal fun Density.classTableRowNeed(scale: Float): Dp = classTableNameLines(scale) + classTableHintLine(scale) + cellInsets()

/** Two lines of name, as they are laid out: what a one-period row keeps for the name. */
internal fun Density.classTableNameLines(scale: Float): Dp = line(classTableNameFontSize(scale), NAME_LINE_HEIGHT) * 2
