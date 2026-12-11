package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.screen.classtable.clubs.clubDisplayColor
import org.ntust.app.tigerduck.ui.screen.classtable.courseSecondaryTextColor
import org.ntust.app.tigerduck.ui.screen.classtable.courseTextColor
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import kotlin.math.roundToInt

/**
 * "Your clubs on your class table": Subscribe to clubs, in the class table's ⋮, lists the
 * school's clubs; a club subscribed there puts its activities on the class table in its color,
 * and on Home's time machine too.
 */
internal fun clubsPage() = WhatsNewPage.Feature(
    id = "clubs",
    visual = WhatsNewVisual.Custom { animate -> ClubsDemo(animate) },
    title = WhatsNewText(
        en = "Your clubs on your class table",
        zhHant = "社團活動排進課表",
    ),
    body = WhatsNewText(
        en = "Choose Subscribe to clubs under More actions, at the class table's top right, and add your clubs.\nTheir activities show on the class table in each club's color, and on Home's time machine too. Tap one for its details.",
        zhHant = "在課表右上角的「更多操作」選「訂閱社團」，加入你的社團。\n社團活動會以社團的顏色排進課表，也會出現在首頁的時光機，點一下就能看詳細資訊。",
    ),
)

private val clubName = WhatsNewText(en = "Guitar Club", zhHant = "吉他社")
private val clubsDemoDescription = WhatsNewText(
    en = "Demo: on the class table, More actions, then Subscribe to clubs, opens the list of clubs. Guitar Club is subscribed, and after Close its activity shows on the class table in the club's color.",
    zhHant = "示範：在課表點「更多操作」、「訂閱社團」，打開社團列表。訂閱吉他社再點「關閉」，社團活動就以社團的顏色出現在課表上。",
)

/** The club's color, as clubs store theirs: the course palette's coral. */
private const val CLUB_RGB = 0xFF6B6B

private const val CLUBS_LOOP_MILLIS = 10_000

// The steps, as parts of the loop: the menu, Subscribe to clubs, the club's ⊕, Close, the block.
private const val MENU_OPEN = 0.12f
private const val CLUBS_TAPPED = 0.25f
private const val SHEET_UP = 0.32f
private const val SUBSCRIBED = 0.44f
private const val CLOSED = 0.62f
private const val SHEET_DOWN = 0.69f
private const val BLOCK_SHOWN = 0.76f
private const val RESET = 0.95f

@Composable
private fun ClubsDemo(animate: Boolean) {
    // Still: back on the class table, the club's activity on it.
    val clock = demoClock(animate, CLUBS_LOOP_MILLIS, still = 0.85f)
    val t = { clock.value }
    val sheet = { span(t(), CLUBS_TAPPED, SHEET_UP) * (1f - span(t(), CLOSED, SHEET_DOWN)) }
    val subscribed = { span(t(), SUBSCRIBED - 0.01f, SUBSCRIBED + 0.01f) }
    // 已訂閱 opens once the fingertip has lifted.
    val listed = { span(t(), SUBSCRIBED + 0.02f, SUBSCRIBED + 0.08f) }
    val block = { span(t(), SHEET_DOWN, BLOCK_SHOWN) * (1f - span(t(), RESET, 0.99f)) }
    MockScreen(clubsDemoDescription.resolve()) {
        MockOwnClassTable(week = 12) {
            ClubBlock(Modifier.graphicsLayer {
                alpha = block()
                scaleX = 0.8f + 0.2f * block()
                scaleY = scaleX
            })
        }
        MockClassTableMenu(
            shown = { window(t(), MENU_OPEN, CLUBS_TAPPED + 0.01f) },
            pressed = { id -> if (id == "clubs") window(t(), CLUBS_TAPPED - 0.03f, CLUBS_TAPPED + 0.01f) else 0f },
        )
        MockScrim(sheet)
        SubscribeSheet(Modifier.graphicsLayer { translationY = (1f - sheet()) * size.height }, subscribed, listed)
        // ⋮, Subscribe to clubs, the club's ⊕, then Close.
        Fingertip("more", shown = { window(t(), 0.02f, MENU_OPEN + 0.01f) }, press = { span(t(), MENU_OPEN - 0.04f, MENU_OPEN) })
        Fingertip("clubs", shown = { window(t(), MENU_OPEN + 0.02f, CLUBS_TAPPED + 0.01f) }, press = { span(t(), CLUBS_TAPPED - 0.04f, CLUBS_TAPPED) })
        Fingertip("subscribe", shown = { window(t(), SHEET_UP + 0.02f, SUBSCRIBED + 0.02f) }, press = { span(t(), SUBSCRIBED - 0.04f, SUBSCRIBED) })
        Fingertip("close", shown = { window(t(), SUBSCRIBED + 0.08f, CLOSED + 0.01f) }, press = { span(t(), CLOSED - 0.04f, CLOSED) })
    }
}

/**
 * The club's activity on Wednesday's column, as the real block draws one: the course block's fill
 * of the club's color, a 3dp bar of it on the leading edge, the name and, this tall, the place.
 * 4.1.1's long-press demo marks it with [modifier] for its fingertip, and fades it as ignored.
 */
@Composable
internal fun ClubBlock(modifier: Modifier) {
    val style = LocalVisualStylePolicy.current
    val light = Color(0xFF000000.toInt() or CLUB_RGB)
    val fill = style.classTableCourseFill(light, clubDisplayColor(CLUB_RGB), TigerDuckTheme.isDarkMode)
    Box(
        // [modifier] after the cell's offset: a layer before it would fade the block outside its
        // own bounds, which a layer with any alpha cuts off.
        Modifier
            .mockClassTableCell(day = 2, row = 4, rows = 2)
            .then(modifier)
            .clip(mockBlockShape())
            .background(MaterialTheme.colorScheme.background)
            .background(fill),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(light))
        BlockName(clubName.resolve(), style.courseTextColor, Modifier.align(Alignment.Center).padding(start = 5.dp, end = 2.dp, bottom = 10.dp))
        MockText(
            "TR-313",
            Modifier.align(Alignment.BottomStart).padding(start = 6.dp, end = 2.dp, bottom = 3.dp),
            size = 7.sp,
            weight = FontWeight.Normal,
            color = style.courseSecondaryTextColor,
        )
    }
}

/** A block's name: up to two lines, centered, at a size the font scale leaves alone, as [MockText]'s. */
@Composable
private fun BlockName(text: String, color: Color, modifier: Modifier) {
    val size = with(LocalDensity.current) { 8.5.dp.toSp() }
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        fontSize = size,
        lineHeight = size * 1.2f,
        fontWeight = FontWeight.SemiBold,
        color = color,
        textAlign = TextAlign.Center,
        maxLines = 2,
    )
}

/**
 * 訂閱社團, up from the bottom: its title and Close, the search, 已訂閱 opening to the club by
 * [listed] (0 to 1), and 所有社團, where the club's ⊕ turns to ✓ by [subscribed].
 */
@Composable
private fun SubscribeSheet(modifier: Modifier, subscribed: () -> Float, listed: () -> Float) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .fillMaxSize()
            .padding(top = 34.dp)
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .background(colors.surfaceContainerLow),
    ) {
        // As tall as it is, past the sheet's bottom, which cuts it off.
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)) {
            Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(28.dp).height(4.dp).clip(CircleShape).background(colors.onSurfaceVariant.copy(alpha = 0.4f)))
            }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                MockText(stringResource(R.string.class_table_subscribe_clubs), Modifier.weight(1f), size = 12.sp, weight = FontWeight.Bold)
                Box(Modifier.tapTarget("close").padding(horizontal = 8.dp, vertical = 4.dp)) {
                    MockText(stringResource(R.string.action_close), size = 10.sp, weight = FontWeight.SemiBold, color = colors.primary)
                }
            }
            Spacer(Modifier.height(4.dp))
            SearchField()
            Column(Modifier.revealHeight(listed)) {
                SectionHeader(stringResource(R.string.class_table_club_section_subscribed))
                SubscribedRow()
            }
            SectionHeader(stringResource(R.string.class_table_club_section_all))
            ClubRow(name = null, subscribed = { 0f })
            ClubRow(name = clubName.resolve(), subscribed = subscribed, Modifier.tapTarget("subscribe"))
            ClubRow(name = null, subscribed = { 0f })
            ClubRow(name = null, subscribed = { 0f })
        }
    }
}

/** As tall as [fraction] (0 to 1) of what it holds, cut off below, so it opens in place. */
private fun Modifier.revealHeight(fraction: () -> Float): Modifier = clipToBounds().layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    val height = (placeable.height * fraction().coerceIn(0f, 1f)).roundToInt()
    layout(placeable.width, height) { placeable.place(0, 0) }
}

@Composable
private fun SearchField() {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(24.dp)
            .border(1.dp, colors.outline, FieldShape)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(5.dp))
        MockText(stringResource(R.string.class_table_club_search_prompt), size = 9.sp, weight = FontWeight.Normal, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun SectionHeader(title: String) {
    MockText(
        title,
        Modifier.padding(start = 12.dp, top = 8.dp, bottom = 3.dp),
        size = 9.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The club under 已訂閱: its color square, its name and tagline, and the handle that drags it. */
@Composable
private fun SubscribedRow() {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF000000.toInt() or CLUB_RGB)))
        Spacer(Modifier.width(8.dp))
        ClubLabel(clubName.resolve(), Modifier.weight(1f))
        Icon(Icons.Filled.DragHandle, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
    }
}

/** A club of 所有社團, [name] or a line for one: ⊕ to subscribe, ✓ once [subscribed]. */
@Composable
private fun ClubRow(name: String?, subscribed: () -> Float, iconModifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (name != null) ClubLabel(name, Modifier.weight(1f))
        else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextLine(0.45f, height = 6.dp, strong = true)
            TextLine(0.7f, height = 4.dp)
        }
        Box(iconModifier.size(16.dp)) {
            Icon(
                Icons.Filled.AddCircleOutline,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 1f - subscribed() },
            )
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = subscribed() },
            )
        }
    }
}

@Composable
private fun ClubLabel(name: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        MockText(name, size = 10.sp, weight = FontWeight.Normal)
        TextLine(0.7f, height = 4.dp)
    }
}
