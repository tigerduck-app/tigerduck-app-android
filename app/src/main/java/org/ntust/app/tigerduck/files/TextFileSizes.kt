package org.ntust.app.tigerduck.files

import kotlin.math.abs
import kotlin.math.roundToInt

/** The text viewer's sizes, in dp, the iPhone's list (tigerduck-app#1350). */
object TextFileSizes {
    val LISTED = listOf(8, 9, 10, 11, 12, 13, 14, 16, 18, 20, 22, 24)

    /** What a file starts at while the phone's own text size is the usual one. */
    const val USUAL = 12

    /** The listed size nearest [size], which past the largest stays as it is, for a phone whose text is larger still. */
    fun nearest(size: Float): Int =
        if (size > LISTED.last()) size.roundToInt() else LISTED.minBy { abs(it - size) }

    /** What the menu lists: the sizes, and [start] and [shown] with them where they are past the largest. */
    fun choices(start: Int, shown: Int): List<Int> = (LISTED + start + shown).distinct().sorted()
}
