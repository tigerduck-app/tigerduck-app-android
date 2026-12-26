// The timetable grid proper — weekday columns, period rows, and the
// scroll plumbing. Renders cells but does not know what a cell looks
// like; that is ClassTableCourseCell / ClassTableConflictCells.

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.clubs.ClubOccurrence
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import kotlin.math.ceil

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TimetableGrid(
    /**
     * The collected course list, not `viewModel.courses.value`: a plain read
     * of the StateFlow registers no dependency, so a course added into rows
     * and days already on screen left every other input here unchanged and
     * the grid was skipped until the next restart.
     */
    courses: List<Course>,
    /** Print each course's room in its cell's corner; see [CourseRoomHint]. */
    showRoomHints: Boolean,
    weekdays: List<Int>,
    periods: List<org.ntust.app.tigerduck.data.model.TimetablePeriod>,
    courseNosWithAssignments: Set<String>,
    /** Courses whose cells carry the ignored mark; none in the exported image. */
    courseNosIgnoringAssignments: Set<String> = emptySet(),
    /** Outline each required course's cell; see [AppPreferences.outlineRequiredCourses]. */
    outlineRequiredCourses: Boolean = false,
    onRename: (Course) -> Unit = {},
    onDelete: (Course) -> Unit = {},
    onPickColor: (Course) -> Unit = {},
    /** Null leaves the action out of the long-press menu. */
    onToggleIgnoreAssignments: ((Course) -> Unit)? = null,
    onPickConflict: (Course, Course, Int, String) -> Unit = { _, _, _, _ -> },
    /** A tap on a course: the course, its weekday and the period tapped. None in an exported image. */
    onSelect: (course: Course, weekday: Int, periodId: String) -> Unit = { _, _, _ -> },
    /** False on someone else's class table, whose courses have no long-press menu. */
    editable: Boolean = true,
    /**
     * Where the period rows' block was placed, and each row's height in pixels; the rows are
     * [periods] in order from its top. The page keeps the rows in place across a switch with it.
     */
    onRowsPlaced: ((rows: LayoutCoordinates, rowHeightPx: Float) -> Unit)? = null,
    /** The week from today whose course changes the blocks show; null for a plain timetable. */
    thisWeek: ClassTableWeek? = null,
    /** The minute of the day the current-time line marks; null for none. */
    nowMinute: Int? = null,
    /** The subscribed clubs' activities by weekday, drawn where the courses leave room; none in an exported image. */
    clubs: Map<Int, List<ClubOccurrence>> = emptyMap(),
    onClubTap: (List<ClubOccurrence>) -> Unit = {},
    clubMenu: ClubBlockMenu? = null,
    /** The courses withdrawn from, drawn grey where the [courses] leave room. */
    withdrawn: List<Course> = emptyList(),
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // The app's own long-press vibration, through the Vibration setting; none without a menu.
    val onLongPress: (() -> Unit)? = if (editable) {
        { Haptics.perform(context, HapticScenario.ClassTableLongPress) }
    } else {
        null
    }
    val dayLabels = weekdayLabels()
    val fontScale = LocalDensity.current.fontScale
    val cellHeight = classTableCellHeight()
    val style = LocalVisualStylePolicy.current
    val periodColWidth = style.classTablePeriodColumnWidth(fontScale)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            // Outside the padding, so the bands run from edge to edge.
            .classTableRowBands(style, MaterialTheme.colorScheme.onSurface, periods.size, cellHeight)
            .padding(horizontal = 4.dp)
    ) {
        val dayColWidth = (maxWidth - periodColWidth) / weekdays.size
        val totalHeight = cellHeight * periods.size

        Column(modifier = Modifier.fillMaxWidth()) {
            ClassTableWeekdayHeader(weekdays, dayLabels, periodColWidth, dayColWidth, thisWeek?.todayWeekday, thisWeek?.termWeek, thisWeek?.holidays.orEmpty())

            // Grid body — use Box with absolute positioning so blocks can span rows.
            // Offsets from the top left in either direction: a Box aligns to the
            // start, which in a right-to-left language put every block at the right
            // edge before its offset pushed it off the screen.
            val rowHeightPx = with(LocalDensity.current) { cellHeight.toPx() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(totalHeight)
                    .then(
                        if (onRowsPlaced == null) Modifier
                        else Modifier.onGloballyPositioned { onRowsPlaced(it, rowHeightPx) }
                    ),
                contentAlignment = AbsoluteAlignment.TopLeft,
            ) {
                ClassTablePeriodLabels(periods, periodColWidth, cellHeight)

                // What each slot shows, worked out once for both passes below.
                val roles = remember(courses, periods, weekdays) {
                    weekdays.map { weekday ->
                        periods.indices.map { ClassTableCellLayout.roleAt(courses, periods, weekday, it) }
                    }
                }

                // Empty slots first, drawn at once: a course fading out of a
                // slot sits above them, and the grid itself never fades.
                ClassTableEmptySlots(roles, periodColWidth, dayColWidth, cellHeight, weekdays, thisWeek)

                // Then the courses, each slot keyed by its day and period so
                // a switch fades only the slots whose courses change.
                weekdays.forEachIndexed { dayIndex, weekday ->
                    val x = periodColWidth + dayColWidth * dayIndex

                    periods.forEachIndexed { periodIndex, period ->
                        val y = cellHeight * periodIndex
                        val role = roles[dayIndex][periodIndex]
                        // Solo cells only: a 衝堂 cluster splits the cell and
                        // leaves no corner to print in.
                        val roomHint = if (showRoomHints && role is CellRole.SoloStart) {
                            CourseRoomHint.room(role.course, weekday, period.id)
                        } else {
                            null
                        }
                        // A 衝堂 cluster keeps the weekly look but for its assessments, as on iOS.
                        val marks = thisWeek?.marks(role, weekday, periods.drop(periodIndex).map { it.id }) ?: SlotMarks()

                        key(weekday, period.id) {
                            CourseSlotFade(
                                target = SlotCourses(role, roomHint, courseNosWithAssignments, courseNosIgnoringAssignments, marks),
                                key = { ClassTableCellLayout.contentKey(it.role, it.roomHint) },
                                modifier = Modifier.absoluteOffset(x = x, y = y),
                                contentModifier = { Modifier.holidayFade(it.marks.holiday, it.role) },
                            ) { slot ->
                                CourseSlot(
                                    role = slot.role,
                                    weekday = weekday,
                                    periodId = period.id,
                                    periods = periods,
                                    periodIndex = periodIndex,
                                    roomHint = slot.roomHint,
                                    dayColWidth = dayColWidth,
                                    cellHeight = cellHeight,
                                    onSelect = onSelect,
                                    courseNosWithAssignments = slot.withAssignments,
                                    courseNosIgnoringAssignments = slot.ignoringAssignments,
                                    outlineRequiredCourses = outlineRequiredCourses,
                                    onLongPress = onLongPress,
                                    onRename = onRename,
                                    onPickColor = onPickColor,
                                    onToggleIgnoreAssignments = onToggleIgnoreAssignments,
                                    onDelete = onDelete,
                                    onPickConflict = onPickConflict,
                                    marks = slot.marks,
                                    showsRooms = showRoomHints,
                                )
                            }
                        }
                    }
                }

                WithdrawnCourseBlocks(
                    withdrawn, courses, weekdays, periods, periodColWidth, dayColWidth, cellHeight,
                    WithdrawnBlockActions(onSelect, onLongPress, onDelete), clubs,
                )

                // The clubs' activities, in what room the courses and higher clubs leave them.
                val clubActions = ClubBlockActions(onClubTap, clubMenu.takeIf { editable }, onLongPress)
                weekdays.forEachIndexed { dayIndex, weekday ->
                    clubs[weekday]?.let { day ->
                        ClassTableClubColumn(day, courses, weekday, periods, periodColWidth + dayColWidth * dayIndex, dayColWidth, cellHeight, clubActions)
                    }
                }

                val today = thisWeek?.todayWeekday?.let(weekdays::indexOf)?.takeIf { it >= 0 }
                if (today != null && nowMinute != null) {
                    ClassTableNowLine(
                        minute = nowMinute,
                        periods = periods,
                        cellHeight = cellHeight,
                        x = periodColWidth,
                        width = dayColWidth * weekdays.size,
                    )
                }
            }
        }
    }
}

/** The columns' weekday names, by weekday, Monday 1. */
@Composable
private fun weekdayLabels(): List<String> = listOf(
    "",
    stringResource(R.string.weekday_mon_short),
    stringResource(R.string.weekday_tue_short),
    stringResource(R.string.weekday_wed_short),
    stringResource(R.string.weekday_thu_short),
    stringResource(R.string.weekday_fri_short),
    stringResource(R.string.weekday_sat_short),
    stringResource(R.string.weekday_sun_short),
)

/**
 * What one slot shows: the courses that start in it, the room printed in its corner and the
 * marks, kept with them so courses fading out keep the marks they had.
 */
private data class SlotCourses(
    val role: CellRole,
    val roomHint: String?,
    val withAssignments: Set<String>,
    val ignoringAssignments: Set<String>,
    /** A solo block as the school changed it on its column's date, or a cluster's assessed courses. */
    val marks: SlotMarks = SlotMarks(),
)

/** The courses that start in one slot, drawn from the slot's own corner; the grid places it. */
@Composable
private fun CourseSlot(
    role: CellRole,
    weekday: Int,
    periodId: String,
    /** The table's periods and the slot's place in them, which a 衝堂 cluster reads its rows from. */
    periods: List<org.ntust.app.tigerduck.data.model.TimetablePeriod>,
    periodIndex: Int,
    roomHint: String?,
    dayColWidth: Dp,
    cellHeight: Dp,
    onSelect: (course: Course, weekday: Int, periodId: String) -> Unit,
    courseNosWithAssignments: Set<String>,
    courseNosIgnoringAssignments: Set<String>,
    outlineRequiredCourses: Boolean,
    onLongPress: (() -> Unit)?,
    onRename: (Course) -> Unit,
    onPickColor: (Course) -> Unit,
    onToggleIgnoreAssignments: ((Course) -> Unit)?,
    onDelete: (Course) -> Unit,
    onPickConflict: (Course, Course, Int, String) -> Unit,
    marks: SlotMarks,
    showsRooms: Boolean,
) {
    when (role) {
        is CellRole.SoloStart -> SoloCourseCell(
            course = role.course,
            roomHint = roomHint,
            spanCount = role.spanCount,
            dayColWidth = dayColWidth,
            cellHeight = cellHeight,
            x = 0.dp,
            y = 0.dp,
            weekday = weekday,
            periodId = periodId,
            hasAssignment = role.course.courseNo in courseNosWithAssignments,
            assignmentsIgnored = role.course.courseNo in courseNosIgnoringAssignments,
            outlineRequired = outlineRequiredCourses,
            onTap = { onSelect(role.course, weekday, periodId) },
            onLongPress = onLongPress,
            onRename = onRename,
            onPickColor = onPickColor,
            onToggleIgnoreAssignments = onToggleIgnoreAssignments,
            onDelete = onDelete,
            change = marks.change,
            showsRooms = showsRooms,
        )

        is CellRole.ConflictStart -> ConflictCourseCell(
            cellRole = role,
            dayColWidth = dayColWidth,
            cellHeight = cellHeight,
            x = 0.dp,
            y = 0.dp,
            weekday = weekday,
            periodId = periodId,
            clusterPeriods = periods.drop(periodIndex).take(role.combinedSpan).map { it.id },
            assessed = marks.assessed,
            hasAssignmentA = role.courseA.courseNo in courseNosWithAssignments,
            hasAssignmentB = role.courseB.courseNo in courseNosWithAssignments,
            assignmentsIgnoredA = role.courseA.courseNo in courseNosIgnoringAssignments,
            assignmentsIgnoredB = role.courseB.courseNo in courseNosIgnoringAssignments,
            outlineRequired = outlineRequiredCourses,
            onPickConflict = onPickConflict,
            onLongPress = onLongPress,
            onRename = onRename,
            onPickColor = onPickColor,
            onToggleIgnoreAssignments = onToggleIgnoreAssignments,
            onDelete = onDelete,
        )

        is CellRole.MultiConflictStart -> MultiConflictCourseCell(
            cellRole = role,
            dayColWidth = dayColWidth,
            cellHeight = cellHeight,
            x = 0.dp,
            y = 0.dp,
            weekday = weekday,
            assessed = marks.assessed,
            hasAssignment = { courseNo -> courseNo in courseNosWithAssignments },
            assignmentsIgnored = { courseNo -> courseNo in courseNosIgnoringAssignments },
            outlineRequired = outlineRequiredCourses,
            onSelect = { course, firstPeriodId -> onSelect(course, weekday, firstPeriodId) },
            onLongPress = onLongPress,
            onRename = onRename,
            onPickColor = onPickColor,
            onToggleIgnoreAssignments = onToggleIgnoreAssignments,
            onDelete = onDelete,
        )

        // Rendered as part of an earlier start, or an empty slot drawn under the courses.
        CellRole.Empty, CellRole.Skip -> Unit
    }
}

/**
 * A period's row height. The period column stacks three lines (start / 節 / end) totalling 36sp
 * of line height. That leaves comfortable slack in a 52dp row at the default font scale, but the
 * rows are placed at absolute `cellHeight * index` offsets — so once the text outgrows the row it
 * does not push the next one down, it overlaps it. Grow the row with the system font scale
 * instead: unchanged up to ~1.3x, taller beyond, which is what someone who asked for bigger text
 * wants anyway. The same goes for a larger course name: the row fits two lines of it and the room.
 * The settings' preview draws its cells this tall too.
 */
@Composable
internal fun classTableCellHeight(scale: Float = TigerDuckTheme.courseNameScale): Dp = with(LocalDensity.current) {
    val height = maxOf(52.dp, (40 * fontScale).dp, classTableRowNeed(scale))
    // Whole pixels, so a run of stacked tiles and the rows' offsets add up alike.
    ceil(height.toPx()).toDp()
}
