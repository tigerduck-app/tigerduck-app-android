package org.ntust.app.tigerduck.util

import java.text.NumberFormat
import java.util.Locale

/**
 * A page's text size, in percent of the page's own, and the steps it moves through: the
 * TigerDuck browser's zoom and School Mail's text size, as the iPhone's `PageZoom`
 * (tigerduck-app#1047). Both apply it as the WebView's text zoom, which reflows the text to the
 * page's width. The class table's course names take a range and a step of their own.
 */
object PageZoom {
    const val DEFAULT = 100
    const val MIN = 50
    const val MAX = 200
    const val STEP = 10
    val RANGE = MIN..MAX

    /** The next step up from [percent], or the end of [range]. Off-step values go to the step above. */
    fun zoomIn(percent: Int, range: IntRange = RANGE, step: Int = STEP): Int = ((percent.coerceIn(range) / step + 1) * step).coerceAtMost(range.last)

    /** The next step down from [percent], or the start of [range]. Off-step values go to the step below. */
    fun zoomOut(percent: Int, range: IntRange = RANGE, step: Int = STEP): Int {
        val p = percent.coerceIn(range)
        val below = if (p % step == 0) p - step else p / step * step
        return below.coerceAtLeast(range.first)
    }

    fun canZoomIn(percent: Int, range: IntRange = RANGE): Boolean = percent < range.last
    fun canZoomOut(percent: Int, range: IntRange = RANGE): Boolean = percent > range.first

    fun clamp(percent: Int): Int = percent.coerceIn(MIN, MAX)

    /** [percent] as [locale] writes a percentage: "110%", or "110 %" where a space goes before the sign. */
    fun label(percent: Int, locale: Locale): String = NumberFormat.getPercentInstance(locale).format(percent / 100.0)
}
