package org.ntust.app.tigerduck.data.preferences

import kotlin.math.roundToInt

/**
 * Multiplier applied to the course-name font size on class-table cards.
 * 1.0× = the pre-feature baseline; the buttons in
 * `CourseNameSizeSettingsScreen` write a normalized value here via
 * [AppState.courseNameScale], in steps of 10 percent ([PERCENT_RANGE]).
 *
 * Range is intentionally narrow: below 0.8× names become unreadable
 * inside the cell, above 1.6× they overflow before Compose's clipping
 * rescues them. Values snap to 0.05× ticks, as the slider before the
 * buttons stored them: one of those, 1.05×, stays as it is until a button
 * moves it to the next 10 percent.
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

    fun percent(scale: Float): Int = (normalize(scale) * 100).roundToInt()

    fun normalize(value: Float): Float {
        val clamped = value.coerceIn(MIN, MAX)
        val stepped = (clamped / STEP).roundToInt() * STEP
        return stepped.coerceIn(MIN, MAX)
    }
}
