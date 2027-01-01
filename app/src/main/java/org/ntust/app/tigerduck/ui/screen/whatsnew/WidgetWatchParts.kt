package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.shared.time.TimeRange
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.courseColorPalette
import org.ntust.app.tigerduck.widget.WidgetTheme
import org.ntust.app.tigerduck.widget.content.widgetTile
import java.time.LocalDate

/** A class on the widget: its start, name, room, color in the course palette, and how far it is if it's going on. */
private class WidgetClass(val start: String, val name: WhatsNewText, val room: String, val color: Int, val progress: Float? = null)

/** The class going on, as far along as the watch's countdown says. */
private const val GOING_ON = 0.57f

private val ownClasses = listOf(
    WidgetClass("10:20", WhatsNewText(en = "Calculus", zhHant = "微積分"), "TR-313", color = 2, progress = GOING_ON),
    WidgetClass("13:20", WhatsNewText(en = "Physics Lab", zhHant = "物理實驗"), "E1-101", color = 1),
    WidgetClass("15:30", WhatsNewText(en = "History", zhHant = "歷史"), "RB-105", color = 5),
)

private val classmateClasses = listOf(
    WidgetClass("10:20", WhatsNewText(en = "Chemistry", zhHant = "有機化學"), "E2-301", color = 11, progress = GOING_ON),
    WidgetClass("13:20", WhatsNewText(en = "Management", zhHant = "管理學"), "IB-301", color = 7),
    WidgetClass("15:30", WhatsNewText(en = "Statistics", zhHant = "統計學"), "RB-102", color = 10),
)

/** The people in Choose class table after your own, in import order. */
private val classmateNickname = WhatsNewText(en = "Alex", zhHant = "小明")
private val anotherNickname = WhatsNewText(en = "Jamie", zhHant = "小華")

/** The demo's day, a Wednesday. */
private val widgetDay = LocalDate.of(2026, 12, 2)

/**
 * The Today widget as it lays out at its default size: the weekday and the date, then the classes
 * not over yet, each with its start beside its tile, the class going on outlined with a bar along
 * its bottom. Your classes, turning to a classmate's by [classmate] (0 to 1).
 */
@Composable
internal fun WidgetsDemoTodayWidget(classmate: () -> Float, modifier: Modifier) {
    val colors = if (TigerDuckTheme.isDarkMode) WidgetTheme.Dark else WidgetTheme.Light
    val locale = LocalConfiguration.current.locales[0]
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(colors.background).padding(8.dp)) {
        Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            MockText(
                stringResource(R.string.widget_today_weekday_title, stringResource(R.string.weekday_wed_short)),
                size = 10.sp, weight = FontWeight.Bold, color = colors.onSurface,
            )
            MockText(DateText.day(widgetDay), Modifier.padding(start = 5.dp), size = 8.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
        }
        Box {
            WidgetRows(ownClasses, Modifier.graphicsLayer { alpha = 1f - classmate() })
            WidgetRows(classmateClasses, Modifier.graphicsLayer { alpha = classmate() })
        }
    }
}

@Composable
private fun WidgetRows(classes: List<WidgetClass>, modifier: Modifier) {
    val colors = if (TigerDuckTheme.isDarkMode) WidgetTheme.Dark else WidgetTheme.Light
    val style = LocalVisualStylePolicy.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        classes.forEach { course ->
            // The widget's own tile colors, from a course of the class's color.
            val id = "whatsnew-${course.color}"
            val tile = widgetTile(Course(courseNo = id, courseName = id), mapOf(id to courseColorPalette[course.color]), colors, style)
            Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
                MockText(course.start, Modifier.width(28.dp), size = 9.sp, weight = FontWeight.Bold, color = colors.onSurface)
                Spacer(Modifier.width(4.dp))
                val progress = course.progress
                // A class going on is outlined in its accent: the accent behind a fill inset, as Glance draws it.
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(5.dp))
                        .background(if (progress != null) tile.accent else tile.fill)
                        .padding(if (progress != null) 1.5.dp else 0.dp),
                ) {
                    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(3.5.dp)).background(tile.fill)) {
                        Row(Modifier.weight(1f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            MockText(course.name.resolve(), Modifier.weight(1f), size = 9.sp, color = tile.ink)
                            MockText(course.room, Modifier.padding(start = 4.dp), size = 8.sp, weight = FontWeight.Bold, color = tile.ink)
                        }
                        if (progress != null) {
                            Box(Modifier.fillMaxWidth(progress).height(2.dp).clip(CircleShape).background(tile.accent))
                        }
                    }
                }
            }
        }
    }
}

/**
 * The widget's Choose class table: My class table and each imported person, the one the widget
 * shows marked; the classmate is picked by [classmate] (0 to 1).
 */
@Composable
internal fun WidgetsDemoChooser(classmate: () -> Float, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(colors.background)) {
        Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(8.dp))
            MockText(stringResource(R.string.widget_class_table_choose), size = 13.sp, weight = FontWeight.Normal)
        }
        MockText(
            stringResource(R.string.widget_class_table_choice), Modifier.padding(start = 14.dp, top = 6.dp, bottom = 4.dp),
            size = 11.sp, color = colors.onBackground,
        )
        Column(Modifier.padding(horizontal = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainer)) {
            ChoiceRow(stringResource(R.string.widget_class_table_own), selected = { 1f - classmate() })
            ChoiceDivider()
            ChoiceRow(classmateNickname.resolve(), selected = classmate, Modifier.tapTarget("classmate"))
            ChoiceDivider()
            ChoiceRow(anotherNickname.resolve(), selected = { 0f })
        }
    }
}

@Composable
private fun ChoiceDivider() {
    Box(Modifier.padding(start = 30.dp).fillMaxWidth().height(0.5.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

/** A radio row: the button, as far on as [selected] says, and the name. */
@Composable
private fun ChoiceRow(name: String, selected: () -> Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val on = colors.primary
    val off = colors.onSurfaceVariant
    Row(modifier.fillMaxWidth().height(28.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(12.dp).drawBehind {
                val s = selected()
                val ring = 1.5.dp.toPx()
                drawCircle(lerp(off, on, s), radius = size.minDimension / 2 - ring / 2, style = Stroke(ring))
                if (s > 0f) drawCircle(on, radius = size.minDimension / 4 * s)
            },
        )
        Spacer(Modifier.width(8.dp))
        MockText(name, size = 10.sp, weight = FontWeight.Normal)
    }
}

/** The widest the countdown reads over a class under an hour long, held so the bar doesn't jump. */
private const val WIDEST_COUNTDOWN = "00:00"

/** Class 10:20 to 12:10, in seconds: what the watch's bar runs over. */
private const val CLASS_SECONDS = 110 * 60f

/**
 * The watch's Now & Next, as its card for the class going on reads: `NOW · 10:20–12:10`, the name,
 * the room in bold in the course's color, then the bar and the time left, ticking each second.
 */
@Composable
internal fun WidgetsDemoWatchFace(clock: State<Float>) {
    val course = ownClasses.first()
    val color = courseColorPalette[course.color]
    val countdown by remember(clock) { derivedStateOf { watchCountdownAt(clock.value) } }
    val track = Color.White.copy(alpha = 0.2f)
    val indicator = MaterialTheme.colorScheme.primary
    Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        MockText(stringResource(R.string.watch_now_next_title), size = 7.sp, weight = FontWeight.SemiBold, color = Color.White)
        Spacer(Modifier.height(4.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(color.copy(alpha = 0.22f).compositeOver(Color.Black)).padding(5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MockText("${stringResource(R.string.watch_now)} · ${TimeRange.text("10:20", "12:10")}", size = 6.sp, weight = FontWeight.Normal, color = Color.White.copy(alpha = 0.8f))
            MockText(course.name.resolve(), size = 8.sp, color = Color.White)
            MockText(course.room, size = 8.sp, weight = FontWeight.Bold, color = color)
            Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.weight(1f).height(2.dp).drawBehind {
                        val left = WATCH_COUNTDOWN_START_SECONDS - clock.value * WIDGETS_WATCH_LOOP_MILLIS / 1_000f
                        val done = ((CLASS_SECONDS - left) / CLASS_SECONDS).coerceIn(0f, 1f)
                        val corner = CornerRadius(size.height / 2)
                        drawRoundRect(track, cornerRadius = corner)
                        drawRoundRect(indicator, size = Size(size.width * done, size.height), cornerRadius = corner)
                    },
                )
                Spacer(Modifier.width(4.dp))
                Box(contentAlignment = Alignment.CenterEnd) {
                    MockText(WIDEST_COUNTDOWN, Modifier.graphicsLayer { alpha = 0f }, size = 6.5.sp, weight = FontWeight.SemiBold)
                    MockText(countdown, size = 6.5.sp, weight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}
