// A school holiday's day on this week's class table: its courses and, less, its empty slots drawn
// grey and faded, as iOS `TimetableGridView` (tigerduck-app#1231).

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer

/**
 * How far a slot of a holiday's day fades: its courses to [TimetableFade.HOLIDAY], an empty slot
 * less, to [TimetableFade.HOLIDAY_EMPTY_CELL]. As iOS `ClassTableGrid.CellRole.holidayOpacity`.
 */
internal val CellRole.holidayAlpha: Float
    get() = if (this is CellRole.Empty) TimetableFade.HOLIDAY_EMPTY_CELL else TimetableFade.HOLIDAY

/** No color left, as SwiftUI's `grayscale(1)`. */
private val GRAYSCALE = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/**
 * Draws the slot of [role] on [weekday] grey and faded by [holidayAlpha] when [week] has the day
 * as a holiday; as it is otherwise, a plain timetable's included. One layer takes both, as iOS's
 * `.grayscale(1).opacity(role.holidayOpacity)`, so a block fades as a whole, its text and badges
 * with it.
 */
internal fun Modifier.holidayFade(week: ClassTableWeek?, weekday: Int, role: CellRole): Modifier =
    if (week == null || weekday !in week.holidays) {
        this
    } else {
        graphicsLayer {
            alpha = role.holidayAlpha
            colorFilter = GRAYSCALE
        }
    }
