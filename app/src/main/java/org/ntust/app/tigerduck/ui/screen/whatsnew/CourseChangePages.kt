package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.CourseName
import org.ntust.app.tigerduck.ui.component.courseChangeInk
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableEmptySlot
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.courseColorPalette
import org.ntust.app.tigerduck.ui.theme.courseColorPaletteDark

/**
 * "Course changes on your class table" (#607, #610, #766): the school's changes show on the class
 * table, an assessment as the red dashed line under the course's name, an online class as Online
 * where its room was, a cancelled class struck through; a course's sheet lists its changes ahead.
 * The rest of the app follows them, the watch among it where there is one ([hasWatch] false on a
 * phone with no watch app, as F-Droid's).
 */
internal fun courseChangesPage(hasWatch: () -> Boolean = { true }): WhatsNewPage.Feature {
    val watch = hasWatch()
    return WhatsNewPage.Feature(
        id = "course-changes",
        visual = WhatsNewVisual.Custom { animate -> CourseChangesDemo(animate) },
        title = WhatsNewText(
            en = "Course changes on your class table",
            zhHant = "課表上的課程異動",
        ),
        body = WhatsNewText(
            en = "When the school changes a class, your class table shows it: exams and presentations get a red dashed underline, " +
                "an online class shows Online in place of its room, and a cancelled class is struck through. " +
                "Tap a course to see its changes ahead.\n" +
                if (watch) "Class reminders, Home, widgets and the watch follow them too." else "Class reminders, Home and widgets follow them too.",
            zhHant = "學校調整課程時，課表會直接顯示：考試與報告的課名下有紅色虛線，改為線上的課在教室處顯示「線上」，停課的課會被劃掉。" +
                "點開課程就能看到接下來的異動。\n" +
                if (watch) "上課提醒、首頁、小工具與手錶也會跟著更新。" else "上課提醒、首頁與小工具也會跟著更新。",
        ),
    )
}

private val changesDemoDescription = WhatsNewText(
    en = "Demo: on the class table, a course with an exam is underlined in red dashes, an online class shows Online where its room was, " +
        "and a cancelled class is struck through. Tapping the course with the exam opens it, and its Course changes list names the exam.",
    zhHant = "示範：課表上，有考試的課名下有紅色虛線，線上的課在教室處顯示「線上」，停課的課被劃掉。點開有考試的課程，「課程異動」會列出這次考試。",
)

/** What the school changed of a course's class this week, as the class table draws it. */
internal enum class ChangedClassKind { None, Assessment, Online, Cancelled }

/** A course on the demo's class table: its [color] from the course palette, its [day] column, first [row] and [rows]. */
internal class ChangedClassCourse(
    val name: WhatsNewText,
    val color: Int,
    val day: Int,
    val row: Int,
    val rows: Int,
    val room: String,
    val change: ChangedClassKind = ChangedClassKind.None,
)

/** The course with the exam, which the fingertip opens. */
internal val changedClassExam = ChangedClassCourse(WhatsNewText(en = "Physics", zhHant = "普通物理"), color = 1, day = 2, row = 0, rows = 2, room = "E1-101", change = ChangedClassKind.Assessment)

private val tableCourses = listOf(
    ChangedClassCourse(WhatsNewText(en = "Calculus", zhHant = "微積分"), color = 2, day = 0, row = 0, rows = 2, room = "TR-313"),
    ChangedClassCourse(WhatsNewText(en = "English", zhHant = "英文"), color = 3, day = 1, row = 2, rows = 2, room = "TR-212", change = ChangedClassKind.Cancelled),
    changedClassExam,
    ChangedClassCourse(WhatsNewText(en = "Python", zhHant = "程式設計"), color = 9, day = 3, row = 2, rows = 2, room = "RB-105", change = ChangedClassKind.Online),
    ChangedClassCourse(WhatsNewText(en = "History", zhHant = "歷史"), color = 5, day = 4, row = 0, rows = 2, room = "IB-505"),
    ChangedClassCourse(WhatsNewText(en = "Art", zhHant = "藝術"), color = 0, day = 0, row = 4, rows = 2, room = "T4-301"),
    ChangedClassCourse(WhatsNewText(en = "Music", zhHant = "音樂"), color = 7, day = 3, row = 5, rows = 1, room = "AU-101"),
)

/** [index]'s color in the course palette as the theme draws a course's own fills: the darker one in dark mode. */
internal fun changedClassThemeColor(index: Int): Color =
    if (TigerDuckTheme.isDarkMode) courseColorPaletteDark[index] else courseColorPalette[index]

// The demo's steps, as parts of its loop.
private const val CHANGES_LOOP_MILLIS = 8_000
private const val TAPPED = 0.20f
private const val SHEET_UP = 0.21f
private const val SHEET_HALF = 0.29f
private const val DRAG_FROM = 0.35f
private const val DRAG_TO = 0.47f
private const val SHEET_DOWN = 0.90f

/** The class table's mock screen: wider than most, so a course's name fits its column. */
private val ChangesScreenWidth = 240.dp

@Composable
private fun CourseChangesDemo(animate: Boolean) {
    // Still: the class table with its three marks, before the tap.
    val clock = demoClock(animate, CHANGES_LOOP_MILLIS, still = 0.08f)
    val t = { clock.value }
    MockScreen(changesDemoDescription.resolve(), width = ChangesScreenWidth) {
        ChangesClassTable()
        // The sheet: up to half, dragged up to show its 課程異動, then away.
        CourseChangesSheet(
            Modifier.offset {
                val now = t()
                val top = when {
                    now < DRAG_FROM -> lerp(MockScreenHeight, 120.dp, span(now, SHEET_UP, SHEET_HALF))
                    now < SHEET_DOWN -> lerp(120.dp, 16.dp, span(now, DRAG_FROM, DRAG_TO))
                    else -> lerp(16.dp, MockScreenHeight, span(now, SHEET_DOWN, 0.97f))
                }
                IntOffset(0, top.roundToPx())
            },
        )
        // Tap the course with the exam, then drag its sheet up.
        Fingertip("exam", shown = { window(t(), 0.10f, TAPPED + 0.03f) }, press = { span(t(), TAPPED - 0.03f, TAPPED) })
        SheetDragFingertip(t)
    }
}

/** The finger that drags the sheet up: from low on the sheet to near the top. */
@Composable
private fun SheetDragFingertip(t: () -> Float) {
    val color = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier
            .offset {
                val y = lerp(205.dp, 110.dp, span(t(), DRAG_FROM, DRAG_TO))
                IntOffset((ChangesScreenWidth / 2 - 14.dp).roundToPx(), (y - 14.dp).roundToPx())
            }
            .size(28.dp)
            .graphicsLayer { alpha = window(t(), DRAG_FROM - 0.04f, DRAG_TO + 0.03f) * 0.9f }
            .clip(CircleShape)
            .background(color.copy(alpha = 0.3f)),
    )
}

// The grid: five weekdays after the period column, rows of one period.
private val PeriodColumn = 14.dp
private val DayColumn = (ChangesScreenWidth - 8.dp - PeriodColumn) / 5
private val RowHeight = 34.dp
private const val ROWS = 6

/** Wednesday, the day the week from today starts on, whose label takes the accent. */
private const val TODAY = 2

/**
 * The class table as a week from today, as it is while the school's changes show: the term's week
 * over the period column, today's weekday in the accent, the courses over the empty slots.
 */
@Composable
private fun ChangesClassTable() {
    val colors = MaterialTheme.colorScheme
    val weekdays = listOf(R.string.weekday_mon_short, R.string.weekday_tue_short, R.string.weekday_wed_short, R.string.weekday_thu_short, R.string.weekday_fri_short)
    Column(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 6.dp)) {
        Box(Modifier.fillMaxWidth().height(14.dp)) {
            Box(Modifier.width(PeriodColumn), contentAlignment = Alignment.Center) {
                MockText("W12", size = 6.sp, weight = FontWeight.Bold, color = colors.onSurfaceVariant)
            }
            weekdays.forEachIndexed { day, label ->
                Box(Modifier.offset(x = PeriodColumn + DayColumn * day).width(DayColumn), contentAlignment = Alignment.Center) {
                    MockText(
                        stringResource(label), size = 9.sp, weight = FontWeight.Bold,
                        color = if (day == TODAY) colors.primary else colors.onSurfaceVariant,
                    )
                }
            }
        }
        Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(RowHeight * ROWS)) {
            for (row in 0 until ROWS) {
                Box(Modifier.offset(y = RowHeight * row).width(PeriodColumn).height(RowHeight), contentAlignment = Alignment.Center) {
                    MockText("${row + 1}", size = 9.sp, weight = FontWeight.Bold)
                }
                for (day in 0 until 5) {
                    if (tableCourses.none { it.day == day && row in it.row until it.row + it.rows }) {
                        ClassTableEmptySlot(Modifier.offset(x = PeriodColumn + DayColumn * day, y = RowHeight * row).width(DayColumn).height(RowHeight))
                    }
                }
            }
            tableCourses.forEach { course ->
                ChangedCourseCell(course, if (course === changedClassExam) Modifier.tapTarget("exam") else Modifier)
            }
        }
    }
}

/** [sp] that stays put at any font scale, as [MockText]'s, for text the app's own components draw. */
@Composable
private fun fixedSp(sp: Float): TextUnit = with(LocalDensity.current) { sp.dp.toSp() }

/**
 * A course's block as the class table draws it with the school's change of the day: its name with
 * the assessment's dashes ([CourseName]); a cancelled class faded, struck through and 停課 on its
 * bottom line; an online class `⇄ 線上` there in the change ink; otherwise its room.
 */
@Composable
private fun ChangedCourseCell(course: ChangedClassCourse, target: Modifier) {
    val style = LocalVisualStylePolicy.current
    val dark = TigerDuckTheme.isDarkMode
    val cancelled = course.change == ChangedClassKind.Cancelled
    val online = course.change == ChangedClassKind.Online
    val fill = style.classTableCourseFill(courseColorPalette[course.color], changedClassThemeColor(course.color), dark)
        .let { if (cancelled) it.copy(alpha = it.alpha * 0.4f) else it }
    val ink = style.classTableCourseTextColor(dark).let { if (cancelled) it.copy(alpha = 0.45f) else it }
    val secondary = style.classTableCourseSecondaryTextColor(dark)
    val onDark = style.classTableCourseFillIsDark(dark)
    val changeInk = courseChangeInk(onDark)
    val hint = when (course.change) {
        ChangedClassKind.Cancelled -> stringResource(R.string.course_card_cancelled)
        ChangedClassKind.Online -> stringResource(R.string.course_change_online)
        else -> course.room
    }
    val hintSize = fixedSp(7f)
    val hintLine: Dp = with(LocalDensity.current) { (hintSize * 1.2f).toDp() }
    // The space in a mock's narrow column goes to the letters: labelSmall's spacing would break "Calculus" in two.
    val text = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
    Box(
        Modifier
            .offset(x = PeriodColumn + DayColumn * course.day, y = RowHeight * course.row)
            .width(DayColumn)
            .height(RowHeight * course.rows)
            // Where the cell is placed, so the fingertip finds it there.
            .then(target)
            .padding(1.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(fill),
    ) {
        CourseName(
            text = course.name.resolve(),
            isAssessment = course.change == ChangedClassKind.Assessment,
            onDark = onDark,
            readsAssessment = false,
            style = text,
            color = ink,
            fontSize = fixedSp(9f),
            textAlign = TextAlign.Center,
            textDecoration = if (cancelled) TextDecoration.LineThrough else null,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(2.dp).padding(bottom = hintLine + 2.dp).align(Alignment.Center),
        )
        Row(Modifier.align(Alignment.BottomStart).padding(start = 3.dp, end = 3.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (online) Icon(Icons.Filled.SwapHoriz, contentDescription = null, tint = changeInk, modifier = Modifier.size(hintLine))
            Text(
                hint,
                style = text,
                fontSize = hintSize,
                lineHeight = hintSize * 1.2f,
                fontWeight = if (cancelled || online) FontWeight.SemiBold else FontWeight.Normal,
                color = if (online) changeInk else secondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
