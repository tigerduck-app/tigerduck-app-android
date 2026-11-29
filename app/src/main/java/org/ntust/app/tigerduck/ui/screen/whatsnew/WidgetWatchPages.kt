package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * "Redesigned widgets" (#777, #773), with the watch's Now & Next (#774): a Today widget in its new
 * look switches from your class table to a classmate's, chosen in the widget's own settings, and
 * a watch beside it shows the class going on, its times, a countdown and its room. [hasWatch]
 * false, on a phone with no watch app (F-Droid's, which has no Wear OS), leaves the watch out of
 * the demo, its description and the copy. Read once, as the page is built: it doesn't change.
 */
internal fun widgetsWatchPage(hasWatch: () -> Boolean): WhatsNewPage.Feature {
    val watch = hasWatch()
    val widgets = WhatsNewText(
        en = "The class widgets have a new look: the class going on is outlined, with how far along it is. " +
            "A Today or Week widget can also show a class table you imported: choose whose in the widget's settings.",
        zhHant = "課表小工具換上新設計：正在上的課會加上外框並顯示進度。「今日」或「週視圖」小工具也能顯示匯入的課表，在小工具設定中選擇要顯示誰的。",
    )
    return WhatsNewPage.Feature(
        id = "widgets-watch",
        visual = WhatsNewVisual.Custom { animate -> WidgetsWatchDemo(animate, watch) },
        title = if (watch) {
            WhatsNewText(en = "Redesigned widgets, and more on the watch", zhHant = "小工具重新設計，手錶資訊更完整")
        } else {
            WhatsNewText(en = "Redesigned class widgets", zhHant = "課表小工具重新設計")
        },
        body = if (watch) {
            WhatsNewText(
                en = widgets.en + "\nOn your watch, Now & Next shows the class's times, a countdown to its end and its room.",
                zhHant = widgets.zhHant + "\n手錶的「現在動態」會顯示上課時段、下課倒數與教室。",
            )
        } else {
            widgets
        },
    )
}

private val widgetDemoDescription = WhatsNewText(
    en = "Demo: a Today widget on the home screen lists your classes; touching and holding it, then its settings, " +
        "opens Choose class table, and picking a classmate switches the widget to their classes.",
    zhHant = "示範：桌面上的「今日」小工具列出你的課；長按後點小工具設定，打開「選擇課表」，選了同學，小工具就換成同學的課。",
)
private val watchDemoDescription = WhatsNewText(
    en = " Beside it, a watch shows the class going on, its times, a countdown ticking down and its room.",
    zhHant = "旁邊的手錶顯示正在上的課、上課時段、倒數計時與教室。",
)
private val ownCaption = WhatsNewText(en = "Your class table", zhHant = "你的課表")
private val classmateCaption = WhatsNewText(en = "A classmate's class table", zhHant = "同學的課表")

/** How long the widgets demo's loop runs. */
internal const val WIDGETS_WATCH_LOOP_MILLIS = 10_000

// The demo's steps, as parts of its loop.
private const val HELD = 0.14f
private const val LET_GO = 0.20f
private const val SETTINGS_TAPPED = 0.28f
private const val CHOOSER_IN = 0.29f
private const val CLASSMATE_TAPPED = 0.47f
private const val CHOOSER_OUT = 0.54f
private const val SWITCHED = 0.58f

/** How far the chooser has slid in over the home screen, 0 to 1. */
private fun chooserIn(t: Float) = span(t, CHOOSER_IN, CHOOSER_IN + 0.06f) * (1f - span(t, CHOOSER_OUT, CHOOSER_OUT + 0.06f))

/** How far the widget has turned to the classmate's classes, 0 to 1, and back as the loop ends. */
private fun classmateShown(t: Float) = span(t, SWITCHED, SWITCHED + 0.04f) * (1f - span(t, 0.97f, 0.995f))

@Composable
private fun WidgetsWatchDemo(animate: Boolean, hasWatch: Boolean) {
    // Still: the widget on the classmate's classes.
    val clock = demoClock(animate, WIDGETS_WATCH_LOOP_MILLIS, still = 0.75f)
    val t = { clock.value }
    val description = widgetDemoDescription.resolve() + if (hasWatch) watchDemoDescription.resolve() else ""
    Column(Modifier.demoDescription(description), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            MockScreen(width = if (hasWatch) 176.dp else MockScreenWidth) { HomeScreen(t) }
            if (hasWatch) WidgetsDemoWatch(clock)
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
            DemoCaption(ownCaption.resolve(), alpha = { window(t(), 0f, SWITCHED, fade = 0.02f) })
            DemoCaption(classmateCaption.resolve(), alpha = { window(t(), SWITCHED, 0.99f, fade = 0.02f) })
        }
    }
}

/**
 * The phone's home screen: the Today widget over a few apps. Touched and held, the launcher frames
 * the widget and offers its settings, which open the widget's Choose class table.
 */
@Composable
private fun HomeScreen(t: () -> Float) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(colors.primaryContainer, colors.tertiaryContainer)))) {
        MockText("11:23", Modifier.padding(start = 14.dp, top = 6.dp), size = 8.sp, color = colors.onPrimaryContainer)
        val frame = { window(t(), HELD, SETTINGS_TAPPED + 0.03f) }
        Box(Modifier.padding(start = 8.dp, end = 8.dp, top = 22.dp).fillMaxWidth()) {
            WidgetsDemoTodayWidget(classmate = { classmateShown(t()) }, modifier = Modifier.fillMaxWidth().tapTarget("widget"))
            // The launcher's frame around a widget touched and held.
            Box(
                Modifier.matchParentSize().graphicsLayer { alpha = frame() }
                    .border(1.5.dp, colors.onPrimaryContainer.copy(alpha = 0.8f), RoundedCornerShape(14.dp)),
            )
            // The widget's settings button, which opens its configuration.
            Box(
                Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 30.dp).size(24.dp)
                    .graphicsLayer { alpha = frame() }
                    .clip(CircleShape).background(colors.surfaceContainerHigh).tapTarget("settings"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Edit, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(13.dp))
            }
        }
        AppIcons(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
        WidgetsDemoChooser(
            classmate = { span(t(), CLASSMATE_TAPPED, CLASSMATE_TAPPED + 0.02f) },
            modifier = Modifier.graphicsLayer { translationX = (1f - chooserIn(t())) * size.width },
        )
        // Touch and hold the widget, tap its settings, then pick the classmate.
        Fingertip(
            "widget",
            shown = { window(t(), 0.07f, LET_GO + 0.01f) },
            press = { span(t(), HELD - 0.03f, HELD) * (1f - span(t(), LET_GO - 0.01f, LET_GO)) },
        )
        Fingertip("settings", shown = { window(t(), LET_GO + 0.01f, SETTINGS_TAPPED + 0.02f) }, press = { span(t(), SETTINGS_TAPPED - 0.03f, SETTINGS_TAPPED) })
        Fingertip("classmate", shown = { window(t(), 0.40f, CLASSMATE_TAPPED + 0.03f) }, press = { span(t(), CLASSMATE_TAPPED - 0.03f, CLASSMATE_TAPPED) })
    }
}

/** Rows of apps under the widget. */
@Composable
private fun AppIcons(modifier: Modifier) {
    val dot = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(4) { Box(Modifier.size(22.dp).clip(CircleShape).background(dot)) }
            }
        }
    }
}

/** The watch's countdown at [t] of the loop: the class going on, 47 minutes left as the loop starts. */
internal fun watchCountdownAt(t: Float): String =
    watchCountdownText(WATCH_COUNTDOWN_START_SECONDS - (t.toDouble() * WIDGETS_WATCH_LOOP_MILLIS / 1_000).toLong())

/** How long the class going on has left as the demo's loop starts. */
internal const val WATCH_COUNTDOWN_START_SECONDS = 47 * 60L

/**
 * [seconds] as the watch's countdown reads them, as its own `countdownText`: minutes and seconds
 * under an hour ("59:59"), hours, minutes and seconds from one ("1:50:00").
 */
internal fun watchCountdownText(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = seconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, rest) else "%d:%02d".format(minutes, rest)
}

/** The watch's face: [WidgetsDemoWatchFace] in a round black case [size] across. */
@Composable
private fun WidgetsDemoWatch(clock: State<Float>, size: Dp = 112.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color.Black)
            .border(3.dp, Color(0xFF3A3A3C), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        WidgetsDemoWatchFace(clock)
    }
}
