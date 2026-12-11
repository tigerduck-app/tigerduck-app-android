package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.screen.classtable.courseTextColor
import org.ntust.app.tigerduck.ui.screen.classtable.drawsPeriodTiles
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.courseColorPalette
import org.ntust.app.tigerduck.ui.theme.courseColorPaletteDark

// The user's own class table as 4.1.0's demos draw it: its header with ⋮, the term picker, the
// week from today with the term's week over the period column, a few courses in the course
// palette, and its ⋮ menu in the real order. Tap targets: "more" (the ⋮) and each menu item's id.

/** The grid's period column, its five day columns and its six rows, in the mock screen's 220dp. */
private val PeriodColumn = 18.dp
private val DayColumn = 37.2.dp
private val RowHeight = 28.dp
private const val ROWS = 6

/** Today, in the week from today the table shows: Wednesday's label takes the accent. */
private const val TODAY = 2

/** A course on the grid: its weekday column, first row, rows and color in the course palette. */
private class MockCourse(val day: Int, val row: Int, val rows: Int, val palette: Int)

private val courses = listOf(
    MockCourse(day = 0, row = 0, rows = 2, palette = 2),
    MockCourse(day = 1, row = 2, rows = 2, palette = 5),
    MockCourse(day = 2, row = 0, rows = 2, palette = 4),
    MockCourse(day = 3, row = 1, rows = 2, palette = 3),
    MockCourse(day = 4, row = 3, rows = 2, palette = 7),
    MockCourse(day = 0, row = 4, rows = 2, palette = 1),
)

/**
 * The class table, the term's [week] over the period column, lit by [weekGlow] (0 to 1) when the
 * demo points at it. [overlay] draws over the grid's rows, placed with [mockClassTableCell].
 */
@Composable
internal fun MockOwnClassTable(
    week: Int,
    weekGlow: () -> Float = { 0f },
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
            MockText(stringResource(R.string.feature_class_table), Modifier.weight(1f), size = 15.sp, weight = FontWeight.Bold)
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp).tapTarget("more"),
            )
        }
        Row(Modifier.fillMaxWidth().height(14.dp), verticalAlignment = Alignment.CenterVertically) {
            MockText("115-1", size = 9.sp, weight = FontWeight.SemiBold, color = colors.primary)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.primary, modifier = Modifier.size(12.dp))
            Spacer(Modifier.weight(1f))
            Box(Modifier.width(60.dp)) { TextLine(1f, height = 4.dp) }
        }
        Spacer(Modifier.height(4.dp))
        WeekdayHeader(week, weekGlow)
        Box(Modifier.fillMaxWidth().height(RowHeight * ROWS)) {
            PeriodLabels()
            courses.forEach { CourseBlock(it) }
            overlay()
        }
    }
}

/** Where [rows] rows from [row] of [day]'s column (0 = Monday) are on the grid, as a block fills them. */
internal fun Modifier.mockClassTableCell(day: Int, row: Int, rows: Int): Modifier =
    offset(x = PeriodColumn + DayColumn * day, y = RowHeight * row)
        .width(DayColumn)
        .height(RowHeight * rows)
        .padding(1.dp)

/** [day] columns (0 = Monday's left edge) and [row] rows into the grid, for something drawn over it. */
internal fun Modifier.mockClassTableOffset(day: Float, row: Float): Modifier =
    offset(x = PeriodColumn + DayColumn * day, y = RowHeight * row)

/** The fingertip's id for the course block on [day]'s column (0 = Monday) starting at [row]. */
internal fun mockCourseTarget(day: Int, row: Int) = "course $day $row"

/** A block's corners, as the real grid's: tighter for the period-tiles look. */
@Composable
internal fun mockBlockShape(): RoundedCornerShape =
    RoundedCornerShape(if (LocalVisualStylePolicy.current.drawsPeriodTiles) 4.dp else 6.dp)

/**
 * The weekday names over the grid, today's in the accent as in a week from today, and the term's
 * [week] as W12 over the period column, the way the real header shows it.
 */
@Composable
private fun WeekdayHeader(week: Int, glow: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val days = listOf(
        stringResource(R.string.weekday_mon_short),
        stringResource(R.string.weekday_tue_short),
        stringResource(R.string.weekday_wed_short),
        stringResource(R.string.weekday_thu_short),
        stringResource(R.string.weekday_fri_short),
    )
    Row(Modifier.fillMaxWidth().height(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(PeriodColumn).height(16.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = glow()
                        scaleX = 0.8f + 0.25f * glow()
                        scaleY = scaleX
                    }
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.primaryContainer),
            )
            MockText("W$week", size = 8.sp, weight = FontWeight.Bold, color = colors.onSurfaceVariant)
        }
        days.forEachIndexed { index, day ->
            Box(Modifier.width(DayColumn), contentAlignment = Alignment.Center) {
                MockText(
                    day,
                    size = 9.sp,
                    weight = FontWeight.Bold,
                    color = if (index == TODAY) colors.primary else colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PeriodLabels() {
    Column(Modifier.width(PeriodColumn)) {
        repeat(ROWS) { row ->
            Box(Modifier.fillMaxWidth().height(RowHeight), contentAlignment = Alignment.Center) {
                MockText("${row + 1}", size = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A course in its palette color, with the fill the user's look gives it, and a line for its name. */
@Composable
private fun CourseBlock(course: MockCourse) {
    val style = LocalVisualStylePolicy.current
    val fill = style.classTableCourseFill(
        courseColorPalette[course.palette],
        courseColorPaletteDark[course.palette],
        TigerDuckTheme.isDarkMode,
    )
    Box(
        Modifier
            .mockClassTableCell(course.day, course.row, course.rows)
            .tapTarget(mockCourseTarget(course.day, course.row))
            .clip(mockBlockShape())
            .background(fill)
            .padding(horizontal = 5.dp, vertical = 6.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            TextLine(0.8f, height = 4.dp, color = style.courseTextColor.copy(alpha = 0.45f))
            TextLine(0.5f, height = 4.dp, color = style.courseTextColor.copy(alpha = 0.25f))
        }
    }
}

/** An item of the ⋮ menu: its tap target, icon and label, red for the reset. */
private class MenuEntry(val id: String, val icon: ImageVector, val label: Int, val danger: Boolean = false)

/** The own table's ⋮ menu in the real order, a divider after each group's last item. */
private val menuGroups = listOf(
    listOf(MenuEntry("add", Icons.Filled.Add, R.string.add_course_title), MenuEntry("clubs", Icons.Filled.Groups, R.string.class_table_subscribe_clubs)),
    listOf(MenuEntry("share", Icons.Filled.QrCode, R.string.class_table_share), MenuEntry("import", Icons.Filled.QrCodeScanner, R.string.class_table_import)),
    listOf(MenuEntry("screenshot", Icons.Filled.Share, R.string.class_table_export_screenshot), MenuEntry("ics", Icons.Filled.CalendarMonth, R.string.class_table_export_ics)),
    listOf(MenuEntry("settings", Icons.Filled.Settings, R.string.action_settings), MenuEntry("reset", Icons.Filled.Sync, R.string.class_table_reset_title, danger = true)),
)

/**
 * The class table's ⋮ menu, as the real one on the user's own table, open by [shown] (0 to 1)
 * from the ⋮ at the top right. An item shows it's pressed by [pressed] of its id (0 to 1).
 */
@Composable
internal fun MockClassTableMenu(shown: () -> Float, pressed: (String) -> Float = { 0f }) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxSize().padding(top = 28.dp, end = 8.dp), contentAlignment = Alignment.TopEnd) {
        Column(
            Modifier
                .graphicsLayer {
                    alpha = shown()
                    scaleX = 0.85f + 0.15f * shown()
                    scaleY = scaleX
                    transformOrigin = TransformOrigin(1f, 0f)
                }
                .width(128.dp)
                .shadow(4.dp, shape)
                .clip(shape)
                .background(colors.surfaceContainer)
                .padding(vertical = 4.dp),
        ) {
            menuGroups.forEachIndexed { index, group ->
                if (index > 0) HorizontalDivider(Modifier.padding(vertical = 2.dp), color = colors.outlineVariant)
                group.forEach { MenuItem(it, pressed) }
            }
        }
    }
}

@Composable
private fun MenuItem(entry: MenuEntry, pressed: (String) -> Float) {
    val colors = MaterialTheme.colorScheme
    val ink = if (entry.danger) colors.error else colors.onSurface
    val highlight = colors.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .height(18.dp)
            .tapTarget(entry.id)
            .drawBehind { drawRect(highlight.copy(alpha = 0.12f * pressed(entry.id))) }
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(entry.icon, contentDescription = null, tint = if (entry.danger) colors.error else colors.onSurfaceVariant, modifier = Modifier.size(11.dp))
        Spacer(Modifier.width(7.dp))
        MockText(stringResource(entry.label), size = 8.5.sp, color = ink)
    }
}

/** A scrim over the screen behind a sheet, as dark as [shown] (0 to 1) says. */
@Composable
internal fun MockScrim(shown: () -> Float) {
    val scrim = MaterialTheme.colorScheme.scrim
    Box(Modifier.fillMaxSize().drawBehind { drawRect(scrim.copy(alpha = 0.32f * shown())) })
}
