package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.ui.unit.TextUnit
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
