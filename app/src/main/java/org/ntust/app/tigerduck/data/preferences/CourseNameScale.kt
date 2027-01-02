package org.ntust.app.tigerduck.data.preferences

import kotlin.math.roundToInt

/**
 * Multiplier applied to the course-name font size on class-table cards.
 * 1.0× = the pre-feature baseline; the buttons in
 * `CourseNameSizeSettingsScreen` write a normalized value here via
 * [AppState.courseNameScale], in steps of 5 percent ([PERCENT_STEP]).
 *
 * The range and the step are the iPhone's (`CourseCardFontScale`), as the size follows the student
 * between both (`ScheduleDisplayDocument`): a size set there is one of the buttons' steps here, and
 * so is every one an earlier build stored, from 0.8× to 1.6×. Each app's 1.0× is its own default.
 *
 * The class table's rows grow with the names. The widgets' do not as far, so they hold [forWidgets].
 * The watch takes no part: its names are sized for its screen.
 */
object CourseNameScale {
    const val MIN = 0.5f
    const val MAX = 2.0f
    const val STEP = 0.05f
    const val DEFAULT = 1.0f

    /** [MIN] to [MAX] in percent, which the buttons step through. */
    val PERCENT_RANGE: IntRange = percent(MIN)..percent(MAX)

    /** [STEP] in percent, half of a mail's text size step, as the iPhone's (tigerduck-app#1387). */
    const val PERCENT_STEP = 5

    /** The scales the widgets are laid out for: a size outside them draws there as the nearest, as on the iPhone. */
    private val WIDGETS = 0.8f..1.6f

    fun forWidgets(scale: Float): Float = normalize(scale).coerceIn(WIDGETS)

    fun percent(scale: Float): Int = (normalize(scale) * 100).roundToInt()

    fun normalize(value: Float): Float {
        val clamped = value.coerceIn(MIN, MAX)
        val stepped = (clamped / STEP).roundToInt() * STEP
        return stepped.coerceIn(MIN, MAX)
    }
}
