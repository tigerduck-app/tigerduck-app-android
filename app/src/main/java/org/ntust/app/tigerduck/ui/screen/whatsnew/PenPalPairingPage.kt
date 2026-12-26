package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.ui.screen.classtable.courseTextColor
import org.ntust.app.tigerduck.ui.theme.LocalVisualStylePolicy
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.courseColorPalette
import org.ntust.app.tigerduck.ui.theme.courseColorPaletteDark

/**
 * "Pen pals": one phone shows its pairing code from Share class table; the other reads it with
 * the scanner, in the menu of a long press on Home, and asks to pair; the code's owner accepts; both name
 * the new pen pal, whose class table the class table tab's menu then lists.
 */
internal fun penPalsPage() = WhatsNewPage.Feature(
    id = "pen-pals",
    visual = WhatsNewVisual.Custom { animate -> PenPalsDemo(animate) },
    title = WhatsNewText(en = "Pen pals", zhHant = "筆友"),
    body = WhatsNewText(
        en = "Scan each other's QR code to become pen pals. Your class tables stay up to date for each other, along with the clubs and unfinished assignments you share.",
        zhHant = "互相掃描 QR Code 就能成為筆友，彼此的課表會一直保持最新，也看得到對方分享的社團和未完成的作業。",
    ),
)

private val pairingDemoDescription = WhatsNewText(
    en = "Demo: one phone shows its pen pal QR code, from Share class table. On the other, a long press on Home, then Scan, opens the scanner, which reads the code and asks Add pen pal, and Accept sends the request. The first phone asks Pen pal request, and Accept pairs them. Each names the new pen pal, then the class table tab's menu lists them, and a tap shows their class table.",
    zhHant = "示範：一支手機顯示筆友 QR Code（從「分享課表」打開）。另一支長按「首頁」，點「掃描」打開掃描器，掃描後詢問「新增筆友」，點「接受」送出邀請。第一支手機出現「筆友邀請」，點「接受」就配對完成。雙方替新筆友取暱稱，課表分頁的選單就會列出對方，點一下就看到對方的課表。",
)
private val scanCaption = WhatsNewText(en = "Scan their QR code", zhHant = "掃描對方的 QR Code")
private val acceptCaption = WhatsNewText(en = "Confirm, and they accept", zhHant = "確認後由對方接受")
private val pairedCaption = WhatsNewText(en = "Now pen pals", zhHant = "成為筆友")

private const val PAIRING_LOOP_MILLIS = 15_000

/** [millis] into the loop, as a part of it. */
private fun at(millis: Int) = millis / PAIRING_LOOP_MILLIS.toFloat()

// The steps: the reader's long press on Home, Scan in its menu and the scanner, the read code's dialog and its
// Accept, the owner's request and its Accept, both nicknames, then the reader's class table tab:
// its menu, the pen pal, and their class table.
private val HOME_PRESS = at(600)
private val HOME_MENU = at(1_300)
private val SCANNER_OPEN = at(2_200)
private val SCANNED = at(4_000)
private val READER_ACCEPT = at(5_200)
private val REQUEST_SHOWN = at(5_600)
private val OWNER_ACCEPT = at(6_900)
private val NAMED = at(8_800)
private val TAB_PRESS = at(9_500)
private val MENU_OPEN = at(10_400)
private val PEN_PAL_TAPPED = at(11_500)
private val RESET = at(14_300)

private val PhoneWidth = 132.dp
private val PhoneHeight = 220.dp

@Composable
private fun PenPalsDemo(animate: Boolean) {
    // Still: the reader's Add pen pal over its class table, beside the owner's code.
    val clock = demoClock(animate, PAIRING_LOOP_MILLIS, still = at(4_800))
    val t = { clock.value }
    Column(Modifier.demoDescription(pairingDemoDescription.resolve()), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MockScreen(width = PhoneWidth, height = PhoneHeight) { OwnerPhone(t) }
            MockScreen(width = PhoneWidth, height = PhoneHeight) { ReaderPhone(t) }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
            DemoCaption(scanCaption.resolve(), alpha = { window(t(), 0f, SCANNED) })
            DemoCaption(acceptCaption.resolve(), alpha = { window(t(), SCANNED, NAMED + 0.02f) })
            DemoCaption(pairedCaption.resolve(), alpha = { window(t(), NAMED + 0.02f, 0.99f) })
        }
    }
}

/** The "Pen pal added" step on either phone: open from after the owner's Accept until a Done. */
private fun named(t: Float) = window(t, OWNER_ACCEPT + 0.01f, NAMED + 0.01f, fade = 0.02f)

/** The owner's phone: the pairing code over the class table, the request, then the nickname. */
@Composable
private fun BoxScope.OwnerPhone(t: () -> Float) {
    val code = { 1f - span(t(), NAMED + 0.01f, NAMED + 0.04f) + span(t(), RESET, 0.99f) }
    PhoneClassTable(owner = null, blocks = ownBlocks)
    MockPairingCodeSheet(
        penPalMei.resolve(),
        qr = 76.dp,
        titleSize = 8.sp,
        modifier = Modifier.graphicsLayer { translationY = (1f - code().coerceIn(0f, 1f)) * size.height },
    )
    val pressed = { target: String -> pressOf(t(), target) }
    MockDialog(
        shown = { window(t(), REQUEST_SHOWN, OWNER_ACCEPT + 0.01f, fade = 0.02f) },
        title = stringResource(R.string.pen_pal_request_title),
        message = penPalJay.resolve(),
        buttons = listOf(
            MockDialogButton(stringResource(R.string.pen_pal_accept), "owner accept", confirms = true),
            MockDialogButton(stringResource(R.string.pen_pal_refuse)),
        ),
        pressed = pressed,
    )
    NicknameDialog(penPalJay.resolve(), done = "owner done", shown = { named(t()) }, pressed = pressed)
    Fingertip("owner accept", shown = { window(t(), OWNER_ACCEPT - 0.05f, OWNER_ACCEPT + 0.01f) }, press = { pressOf(t(), "owner accept") })
    Fingertip("owner done", shown = { window(t(), NAMED - 0.05f, NAMED + 0.01f) }, press = { pressOf(t(), "owner done") })
}

/** The reader's phone: Home, the scanner, the read code's dialogs, then the class table tab's menu. */
@Composable
private fun BoxScope.ReaderPhone(t: () -> Float) {
    val scanned = { span(t(), SCANNED, SCANNED + 0.015f) * (1f - span(t(), RESET, 0.99f)) }
    val penPalShown = { span(t(), PEN_PAL_TAPPED + 0.01f, PEN_PAL_TAPPED + 0.03f) * (1f - span(t(), RESET, 0.99f)) }
    PhoneHome(Modifier.graphicsLayer { alpha = 1f - scanned() })
    // Home's bar marks the tabs for the fingertips; these lie in the same place.
    PhoneClassTable(owner = null, blocks = readerBlocks, Modifier.graphicsLayer { alpha = scanned() * (1f - penPalShown()) }, marksTabs = false)
    PhoneClassTable(owner = penPalMei.resolve(), blocks = ownBlocks, Modifier.graphicsLayer { alpha = penPalShown() }, marksTabs = false)
    PhoneScanner(Modifier.graphicsLayer { alpha = window(t(), SCANNER_OPEN, SCANNED + 0.01f, fade = 0.02f) }, sweep = { (t() * 8f) % 1f })
    ReaderDialogs(t)
    SwitcherMenu(
        shown = { window(t(), MENU_OPEN, PEN_PAL_TAPPED + 0.01f, fade = 0.02f) },
        own = penPalJay.resolve(),
        penPal = penPalMei.resolve(),
        pressed = { window(t(), PEN_PAL_TAPPED - 0.02f, PEN_PAL_TAPPED + 0.01f) },
    )
    MockMenu(shown = { window(t(), HOME_MENU, SCANNER_OPEN + 0.01f, fade = 0.02f) }, width = 72.dp) {
        SwitcherRow(
            Icons.Filled.QrCodeScanner, stringResource(R.string.action_scan), Modifier.tapTarget("scan"),
            pressed = { window(t(), SCANNER_OPEN - 0.02f, SCANNER_OPEN + 0.01f) },
        )
    }
    // A long press on Home, Scan, Accept, Done, a long press on Class table, then the pen pal.
    Fingertip("tab home", shown = { window(t(), at(300), HOME_MENU + 0.01f) }, press = { span(t(), HOME_PRESS, HOME_MENU) })
    Fingertip("scan", shown = { window(t(), HOME_MENU + 0.02f, SCANNER_OPEN + 0.01f) }, press = { span(t(), SCANNER_OPEN - 0.02f, SCANNER_OPEN) })
    Fingertip("reader accept", shown = { window(t(), READER_ACCEPT - 0.05f, READER_ACCEPT + 0.01f) }, press = { pressOf(t(), "reader accept") })
    Fingertip("reader done", shown = { window(t(), NAMED - 0.05f, NAMED + 0.01f) }, press = { pressOf(t(), "reader done") })
    Fingertip("tab classTable", shown = { window(t(), TAB_PRESS - 0.03f, MENU_OPEN + 0.01f) }, press = { span(t(), TAB_PRESS, MENU_OPEN) })
    Fingertip("switch pen pal", shown = { window(t(), MENU_OPEN + 0.03f, PEN_PAL_TAPPED + 0.01f) }, press = { span(t(), PEN_PAL_TAPPED - 0.03f, PEN_PAL_TAPPED) })
}

/** The reader's dialogs: Add pen pal, the wait for the owner, then the nickname. */
@Composable
private fun ReaderDialogs(t: () -> Float) {
    val pressed = { target: String -> pressOf(t(), target) }
    MockDialog(
        shown = { window(t(), SCANNED + 0.01f, READER_ACCEPT + 0.01f, fade = 0.02f) },
        title = stringResource(R.string.pen_pal_add_title),
        message = penPalMei.resolve(),
        buttons = listOf(
            MockDialogButton(stringResource(R.string.pen_pal_accept), "reader accept", confirms = true),
            MockDialogButton(stringResource(R.string.action_cancel)),
        ),
        pressed = pressed,
    )
    MockDialog(
        shown = { window(t(), READER_ACCEPT + 0.01f, OWNER_ACCEPT + 0.01f, fade = 0.02f) },
        title = stringResource(R.string.pen_pal_waiting_title),
        message = penPalMei.resolve(),
        buttons = listOf(MockDialogButton(stringResource(R.string.action_cancel))),
    )
    NicknameDialog(penPalMei.resolve(), done = "reader done", shown = { named(t()) }, pressed = pressed)
}

/** How far [target], a button of the demo's, is pressed at [t]. */
private fun pressOf(t: Float, target: String): Float {
    val tap = when (target) {
        "owner accept" -> OWNER_ACCEPT
        "reader accept" -> READER_ACCEPT
        "owner done", "reader done" -> NAMED
        else -> return 0f
    }
    return window(t, tap - 0.025f, tap + 0.01f, fade = 0.01f)
}

/** Pen pal added: the nickname for [penPal], whose name the field shows until something is typed. */
@Composable
private fun NicknameDialog(penPal: String, done: String, shown: () -> Float, pressed: (String) -> Float) {
    MockDialog(
        shown = shown,
        title = stringResource(R.string.pen_pal_added_title),
        message = stringResource(R.string.pen_pal_added_message),
        buttons = listOf(MockDialogButton(stringResource(R.string.action_done), done, confirms = true)),
        pressed = pressed,
    ) { MockDialogField(stringResource(R.string.class_table_nickname), value = null, placeholder = penPal) }
}

/** Home: its title over a few cards, the bottom bar under them. */
@Composable
private fun PhoneHome(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(colors.surfaceContainerLow)) {
        Column(Modifier.weight(1f).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MockText(stringResource(R.string.feature_home), size = 12.sp, weight = FontWeight.Bold)
            listOf(52.dp, 38.dp, 46.dp).forEach { height ->
                Column(
                    Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(10.dp)).background(colors.surface).padding(7.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    TextLine(0.5f, height = 5.dp, strong = true)
                    TextLine(0.8f, height = 4.dp)
                }
            }
        }
        MockTabBar(AppFeature.HOME)
    }
}

/** The scanner: the camera's dark, a frame, the pairing code inside it, and a line sweeping by [sweep]. */
@Composable
private fun PhoneScanner(modifier: Modifier, sweep: () -> Float) {
    Box(modifier.fillMaxSize().background(Color(0xFF15171A)), contentAlignment = Alignment.Center) {
        Box(Modifier.size(92.dp).border(2.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            MockPairingQr(64.dp, Modifier.graphicsLayer { alpha = 0.85f })
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .align(Alignment.TopCenter)
                    .graphicsLayer { translationY = sweep() * 88.dp.toPx() }
                    .background(Color(0xFF7BE495)),
            )
        }
    }
}

/** A course on a phone's class table: its offset across and down the grid, and its color in the course palette. */
private class PhoneBlock(val x: Dp, val y: Dp, val palette: Int)

private val ownBlocks = listOf(PhoneBlock(0.dp, 4.dp, 2), PhoneBlock(46.dp, 30.dp, 5), PhoneBlock(92.dp, 8.dp, 4), PhoneBlock(23.dp, 84.dp, 7))
private val readerBlocks = listOf(PhoneBlock(23.dp, 0.dp, 3), PhoneBlock(69.dp, 44.dp, 1), PhoneBlock(0.dp, 60.dp, 6), PhoneBlock(92.dp, 96.dp, 2))

/**
 * A class table on a phone: the term and, on someone else's, the [owner]'s name beside it; its
 * courses; the bottom bar on Class table, whose tabs are tap targets when it [marksTabs].
 */
@Composable
private fun PhoneClassTable(owner: String?, blocks: List<PhoneBlock>, modifier: Modifier = Modifier, marksTabs: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(colors.surface)) {
        Column(Modifier.weight(1f).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MockText(stringResource(R.string.feature_class_table), size = 12.sp, weight = FontWeight.Bold)
            Row(Modifier.height(12.dp), verticalAlignment = Alignment.CenterVertically) {
                MockText("115-1", size = 8.sp, weight = FontWeight.SemiBold, color = colors.primary)
                Spacer(Modifier.weight(1f))
                if (owner != null) {
                    MockText(owner, size = 8.sp, color = colors.primary)
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.primary, modifier = Modifier.size(10.dp))
                }
            }
            Box(Modifier.fillMaxSize()) { blocks.forEach { PhoneCourse(it) } }
        }
        MockTabBar(AppFeature.CLASS_TABLE, marksTargets = marksTabs)
    }
}

/** A course in its palette color, with the fill the user's look gives it, and a line for its name. */
@Composable
private fun PhoneCourse(block: PhoneBlock) {
    val style = LocalVisualStylePolicy.current
    val fill = style.classTableCourseFill(courseColorPalette[block.palette], courseColorPaletteDark[block.palette], TigerDuckTheme.isDarkMode)
    Box(
        Modifier.offset(x = block.x, y = block.y).width(22.dp).height(40.dp).clip(mockBlockShape()).background(fill).padding(4.dp),
    ) { TextLine(0.8f, height = 3.dp, color = style.courseTextColor.copy(alpha = 0.45f)) }
}

/**
 * The class table tab's menu, opened over the tab by [shown]: Share class table first, then the
 * student's own class table and the new pen pal's, the pen pal lit by [pressed].
 */
@Composable
private fun SwitcherMenu(shown: () -> Float, own: String, penPal: String, pressed: () -> Float) = MockMenu(shown, width = 104.dp) {
    SwitcherRow(Icons.Filled.QrCode, stringResource(R.string.class_table_share))
    HorizontalDivider(Modifier.padding(vertical = 2.dp), color = MaterialTheme.colorScheme.outlineVariant)
    SwitcherRow(Icons.Filled.Check, own)
    SwitcherRow(null, penPal, Modifier.tapTarget("switch pen pal").graphicsLayer { alpha = 1f }, pressed)
}

/** A tab's menu, opened over the bar by [shown]. */
@Composable
private fun MockMenu(shown: () -> Float, width: Dp, rows: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxSize().padding(start = 18.dp, bottom = 36.dp), contentAlignment = Alignment.BottomStart) {
        Column(
            Modifier
                .graphicsLayer {
                    alpha = shown()
                    scaleX = 0.85f + 0.15f * shown()
                    scaleY = scaleX
                    transformOrigin = TransformOrigin(0.3f, 1f)
                }
                .width(width)
                .shadow(4.dp, shape)
                .clip(shape)
                .background(colors.surfaceContainerHigh)
                .padding(vertical = 4.dp),
            content = rows,
        )
    }
}

@Composable
private fun SwitcherRow(icon: ImageVector?, label: String, modifier: Modifier = Modifier, pressed: () -> Float = { 0f }) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .height(18.dp)
            .background(colors.onSurface.copy(alpha = 0.12f * pressed()))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(11.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(11.dp))
        }
        Spacer(Modifier.width(6.dp))
        MockText(label, size = 8.sp)
    }
}
