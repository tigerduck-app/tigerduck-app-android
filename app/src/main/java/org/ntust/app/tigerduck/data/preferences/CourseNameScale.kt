package org.ntust.app.tigerduck.data.preferences

import kotlin.math.roundToInt

/**
 * Multiplier applied to the course-name font size on class-table cards.
 * 1.0× = the pre-feature baseline; the buttons in
 * `CourseNameSizeSettingsScreen` write a normalized value here via
 * [AppState.courseNameScale], in steps of 5 percent ([PERCENT_STEP]).
 *
 * Range is intentionally narrow: below 0.8× names become unreadable
 * inside the cell, above 1.6× they overflow before Compose's clipping
 * rescues them. Values snap to 0.05× ticks, as the slider before the
 * buttons stored them, so each of those is one of the buttons' steps.
 *
 * Scope mirrors the iOS implementation: phone class-table cells only.
 * `CurrentClassCard` (Home hero) and the watch are intentionally
 * excluded — those surfaces are sized for their containers and a
 * per-app override there would fight the layout.
 */
object CourseNameScale {
    const val MIN = 0.8f
    const val MAX = 1.6f
    const val STEP = 0.05f
    const val DEFAULT = 1.0f

    /** [MIN] to [MAX] in percent, which the buttons step through. */
    val PERCENT_RANGE: IntRange = percent(MIN)..percent(MAX)

    /** [STEP] in percent, half of a mail's text size step, as the iPhone's (tigerduck-app#1387). */
    const val PERCENT_STEP = 5

    fun percent(scale: Float): Int = (normalize(scale) * 100).roundToInt()

    fun normalize(value: Float): Float {
        val clamped = value.coerceIn(MIN, MAX)
        val stepped = (clamped / STEP).roundToInt() * STEP
        return stepped.coerceIn(MIN, MAX)
    }
}
