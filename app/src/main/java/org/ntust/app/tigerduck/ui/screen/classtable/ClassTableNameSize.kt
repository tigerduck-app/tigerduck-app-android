package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A class-table name's size at 1×: the iPhone's (12.32 pt), so both apps draw a course as large.
 * The user's scale (`CourseNameScale`) multiplies it.
 */
private val NAME_SIZE = 12.3.sp

/** A name's line height to its size: 16 sp at 1×, the line the name had before it scaled. */
private const val NAME_LINE_HEIGHT = 1.3f

/** The room or location under a name, a notch smaller, so the name keeps the weight. */
private const val HINT_TO_NAME = 0.85f

internal fun classTableNameFontSize(scale: Float): TextUnit = NAME_SIZE * scale

/** The name's line height, growing with it: a fixed one let a scaled three-line name's lines overlap. */
internal fun classTableNameLineHeight(scale: Float): TextUnit = classTableNameFontSize(scale) * NAME_LINE_HEIGHT

internal fun classTableHintFontSize(scale: Float): TextUnit = classTableNameFontSize(scale) * HINT_TO_NAME

/** A hint's line height to its size. */
private const val HINT_LINE_HEIGHT = 1.2f

/** The cell's padding around its lines, top and bottom together. */
private val ROW_PADDING = 6.dp

internal fun classTableHintLineHeight(scale: Float): TextUnit = classTableHintFontSize(scale) * HINT_LINE_HEIGHT

/**
 * A hint's line in dp. Compose scales the font first and the line height with it, which a large
 * system font scales unevenly, so this takes the font's dp and the ratio, not the line's sp.
 */
internal fun Density.classTableHintLine(scale: Float): Dp = classTableHintFontSize(scale).toDp() * HINT_LINE_HEIGHT

/**
 * The height a period's row needs for two lines of name and one of hint at [scale]: about 50.5 dp
 * at 1x, under the row's 52 dp, and more as the user asks for larger names, which the row then
 * grows to. Lines are measured as Compose lays them out (see [classTableHintLine]).
 */
internal fun Density.classTableRowNeed(scale: Float): Dp =
    classTableNameFontSize(scale).toDp() * (NAME_LINE_HEIGHT * 2) + classTableHintLine(scale) + ROW_PADDING
