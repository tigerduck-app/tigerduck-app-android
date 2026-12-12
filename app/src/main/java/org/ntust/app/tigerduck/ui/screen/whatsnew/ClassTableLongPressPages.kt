package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.screen.classtable.TimetableFade
import org.ntust.app.tigerduck.ui.theme.courseColorPalette
import kotlin.math.roundToInt

/**
 * "Ignore a club activity, copy a location": a club activity's long-press menu on the user's own
 * class table has Ignore activity and Unsubscribe beside Edit color, and an ignored activity stays,
 * faded. A class's location card copies the location on a tap, and opens one too long for it.
 */
internal fun classTableLongPressPage() = WhatsNewPage.Feature(
    id = "class-table-long-press",
    visual = WhatsNewVisual.Custom { animate -> ClassTableLongPressDemo(animate) },
    title = WhatsNewText(
        en = "Ignore a club activity, copy a location",
        zhHant = "忽略社團活動、複製上課地點",
    ),
    body = WhatsNewText(
        en = "Long-press a club activity on the class table to ignore it, which fades it out, or to unsubscribe from the club.\nIn a class's details, tap the location or the instructor to copy it. A location too long for its card opens in full.",
        zhHant = "在課表上長按社團活動，可以忽略這次活動（活動會變淡），或取消訂閱社團。\n在課程資訊裡點一下教室或教師就能複製；放不下的長地點會完整展開。",
    ),
)

private val longPressDemoDescription = WhatsNewText(
    en = "Demo: a long press on a club activity on the class table opens its menu, with Edit color, Ignore activity and Unsubscribe. Ignore activity fades the activity. Then a class opens its details, and a tap on its long location copies it and opens it in full.",
    zhHant = "示範：在課表長按社團活動，打開選單：編輯顏色、忽略活動、取消訂閱。點「忽略活動」後活動變淡。接著點一堂課打開課程資訊，點一下很長的教室，就會複製並完整展開。",
)
private val ignoreCaption = WhatsNewText(en = "Long-press to ignore an activity", zhHant = "長按就能忽略活動")
private val copyCaption = WhatsNewText(en = "Tap the location to copy it", zhHant = "點一下教室就能複製")
private val courseName = WhatsNewText(en = "Linear Algebra", zhHant = "線性代數")
private val longLocation = WhatsNewText(
    en = "International Building IB-101, Lecture Hall",
    zhHant = "國際大樓 IB-101 階梯教室（一樓）",
)

/** The course the demo opens: Tuesday's, from its third row, in the palette's fifth color. */
private const val COURSE_DAY = 1
private const val COURSE_ROW = 2
private const val COURSE_PALETTE = 5

private const val LONG_PRESS_LOOP_MILLIS = 10_000

// The steps, as parts of the loop: the long press, the menu, Ignore, the course, the sheet, the
// location, and back.
private const val PRESS_FROM = 0.06f
private const val MENU_OPEN = 0.17f
private const val IGNORE_TAPPED = 0.32f
private const val COURSE_TAPPED = 0.52f
private const val SHEET_UP = 0.58f
private const val LOCATION_TAPPED = 0.70f
private const val RESET = 0.94f

private val MenuItemHeight = 19.dp
private val MenuHeight = MenuItemHeight * 3 + 13.dp

@Composable
private fun ClassTableLongPressDemo(animate: Boolean) {
    // Still: the activity ignored, faded on the table.
    val clock = demoClock(animate, LONG_PRESS_LOOP_MILLIS, still = 0.40f)
    val t = { clock.value }
    val held = { span(t(), PRESS_FROM, MENU_OPEN) * (1f - span(t(), MENU_OPEN, MENU_OPEN + 0.03f)) }
    val ignored = { span(t(), IGNORE_TAPPED + 0.01f, IGNORE_TAPPED + 0.06f) * (1f - span(t(), RESET, 0.99f)) }
    val sheet = { span(t(), COURSE_TAPPED, SHEET_UP) * (1f - span(t(), RESET, 0.99f)) }
    val opened = { span(t(), LOCATION_TAPPED, LOCATION_TAPPED + 0.06f) * (1f - span(t(), RESET, 0.99f)) }
    Column(Modifier.demoDescription(longPressDemoDescription.resolve()), horizontalAlignment = Alignment.CenterHorizontally) {
        MockScreen {
            MockOwnClassTable(week = 12) {
                ClubBlock(Modifier.graphicsLayer {
                    // The real block fades its fill and bar to 0.4 and its text to 0.45: one layer, here.
                    alpha = 1f - (1f - TimetableFade.FILL) * ignored()
                    val s = 1f - 0.04f * held()
                    scaleX = s
                    scaleY = s
                })
                // Where the fingertip presses the block, over it.
                Box(Modifier.mockClassTableCell(day = 2, row = 4, rows = 2).tapTarget("club"))
                ClubMenu(
                    shown = { window(t(), MENU_OPEN, IGNORE_TAPPED + 0.01f, fade = 0.03f) },
                    pressed = { window(t(), IGNORE_TAPPED - 0.03f, IGNORE_TAPPED + 0.01f) },
                )
            }
            MockScrim(sheet)
            CourseSheet(Modifier.graphicsLayer { translationY = (1f - sheet()) * size.height }, opened)
            ClipboardPreview(shown = { window(t(), LOCATION_TAPPED + 0.01f, 0.90f, fade = 0.03f) })
            // A long press on the activity, Ignore activity, a class, then its location.
            Fingertip("club", shown = { window(t(), 0.02f, MENU_OPEN + 0.03f) }, press = held)
            Fingertip("ignore", shown = { window(t(), MENU_OPEN + 0.05f, IGNORE_TAPPED + 0.01f) }, press = { span(t(), IGNORE_TAPPED - 0.04f, IGNORE_TAPPED) })
            Fingertip(
                mockCourseTarget(COURSE_DAY, COURSE_ROW),
                shown = { window(t(), 0.44f, COURSE_TAPPED + 0.01f) },
                press = { span(t(), COURSE_TAPPED - 0.04f, COURSE_TAPPED) },
            )
            Fingertip("location", shown = { window(t(), SHEET_UP + 0.04f, LOCATION_TAPPED + 0.01f) }, press = { span(t(), LOCATION_TAPPED - 0.04f, LOCATION_TAPPED) })
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
            DemoCaption(ignoreCaption.resolve(), alpha = { window(t(), 0f, 0.42f) })
            DemoCaption(copyCaption.resolve(), alpha = { window(t(), 0.42f, 0.99f) })
        }
    }
}

/** An item of the activity's menu: its icon and label, red for Unsubscribe. */
private class ClubMenuEntry(val id: String, val icon: ImageVector, val label: Int, val danger: Boolean = false)

/**
 * The activity's long-press menu, as the real one: Edit color, Ignore activity, then Unsubscribe in
 * red after a divider. Over the block, open by [shown] (0 to 1); Ignore activity lit by [pressed].
 */
@Composable
private fun ClubMenu(shown: () -> Float, pressed: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier
            .mockClassTableOffset(day = 1.15f, row = 4f)
            .offset(y = -MenuHeight - 2.dp)
            .graphicsLayer {
                alpha = shown()
                scaleX = 0.85f + 0.15f * shown()
                scaleY = scaleX
                transformOrigin = TransformOrigin(0.7f, 1f)
            }
            .width(108.dp)
            .shadow(4.dp, shape)
            .clip(shape)
            .background(colors.surfaceContainer)
            .padding(vertical = 4.dp),
    ) {
        ClubMenuItem(ClubMenuEntry("color", Icons.Filled.Palette, R.string.class_table_club_color_picker_title)) { 0f }
        ClubMenuItem(ClubMenuEntry("ignore", Icons.Filled.VisibilityOff, R.string.class_table_club_ignore_activity), pressed)
        HorizontalDivider(Modifier.padding(vertical = 2.dp), color = colors.outlineVariant)
        ClubMenuItem(ClubMenuEntry("unsubscribe", Icons.Filled.RemoveCircleOutline, R.string.class_table_club_unsubscribe_action, danger = true)) { 0f }
    }
}

@Composable
private fun ClubMenuItem(entry: ClubMenuEntry, pressed: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val highlight = colors.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .height(MenuItemHeight)
            .tapTarget(entry.id)
            .drawBehind { drawRect(highlight.copy(alpha = 0.12f * pressed())) }
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(entry.icon, contentDescription = null, tint = if (entry.danger) colors.error else colors.onSurfaceVariant, modifier = Modifier.size(11.dp))
        Spacer(Modifier.width(7.dp))
        MockText(stringResource(entry.label), size = 8.5.sp, weight = FontWeight.Normal, color = if (entry.danger) colors.error else colors.onSurface)
    }
}

/**
 * The class's details, up from the bottom: its name over a bar of its color, the location card
 * beside the time card, and lines for the rows below. [opened] (0 to 1) opens the location card
 * across the row, over the time card, to the whole location.
 */
@Composable
private fun CourseSheet(modifier: Modifier, opened: () -> Float) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(150.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(colors.surfaceContainerLow)
                .padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(28.dp).height(4.dp).clip(CircleShape).background(colors.onSurfaceVariant.copy(alpha = 0.4f)))
            }
            MockText(courseName.resolve(), size = 13.sp, weight = FontWeight.Bold)
            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(courseColorPalette[COURSE_PALETTE]))
            Box(Modifier.fillMaxWidth().height(50.dp)) {
                DetailCard(
                    stringResource(R.string.course_detail_time_label),
                    Modifier.fillMaxWidth(0.5f).padding(start = 3.dp).align(Alignment.CenterEnd),
                ) { MockText("13:20 - 15:10", size = 10.sp, weight = FontWeight.SemiBold) }
                DetailCard(
                    stringResource(R.string.course_detail_classroom_label),
                    Modifier.widthBetweenHalfAndWhole(opened).tapTarget("location"),
                ) { LocationText(opened) }
            }
            TextLine(0.6f, height = 5.dp)
            TextLine(0.45f, height = 5.dp)
        }
    }
}

/** Half the row, less the gap, closed; the whole row open, as [opened] (0 to 1) goes. Laid out, not recomposed, as it moves. */
private fun Modifier.widthBetweenHalfAndWhole(opened: () -> Float): Modifier = layout { measurable, constraints ->
    val whole = constraints.maxWidth
    val half = whole / 2 - 3.dp.roundToPx()
    val width = (half + (whole - half) * opened()).roundToInt()
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(width, placeable.height) { placeable.place(0, 0) }
}

/** A card of the details: its label over what [value] draws. */
@Composable
private fun DetailCard(label: String, modifier: Modifier, value: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceContainerHighest)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        MockText(label, size = 8.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { value() }
    }
}

/** The location: one line cut short closed, the whole of it open, crossing over as [opened] goes. */
@Composable
private fun LocationText(opened: () -> Float) {
    val size = with(LocalDensity.current) { 9.dp.toSp() }
    Box(contentAlignment = Alignment.Center) {
        MockText(longLocation.resolve(), Modifier.graphicsLayer { alpha = 1f - opened() }, size = 10.sp, weight = FontWeight.SemiBold)
        Text(
            longLocation.resolve(),
            modifier = Modifier.graphicsLayer { alpha = opened() },
            style = MaterialTheme.typography.labelSmall,
            fontSize = size,
            lineHeight = size * 1.25f,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
        )
    }
}

/**
 * Android's preview of what was just copied, at the screen's bottom left, as Android 13 and later
 * show it in place of the app's own toast: the location, on a dark chip, shown by [shown].
 */
@Composable
private fun ClipboardPreview(shown: () -> Float) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.BottomStart) {
        Box(
            Modifier
                .graphicsLayer {
                    alpha = shown()
                    translationY = (1f - shown()) * 8.dp.toPx()
                }
                .width(96.dp)
                .shadow(3.dp, RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp))
                .background(colors.inverseSurface)
                .padding(horizontal = 8.dp, vertical = 7.dp),
        ) {
            MockText(longLocation.resolve(), size = 8.sp, weight = FontWeight.Normal, color = colors.inverseOnSurface)
        }
    }
}
