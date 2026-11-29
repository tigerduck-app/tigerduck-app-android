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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.screen.classtable.classTableExportFileName

/**
 * "Your class table in any calendar": the class table's ⋮ has Export ICS right after Export
 * screenshot, which shares the term as an ICS file; the table's corner shows the term's week.
 */
internal fun classTableMenuPage() = WhatsNewPage.Feature(
    id = "class-table-menu",
    visual = WhatsNewVisual.Custom { animate -> ClassTableMenuDemo(animate) },
    title = WhatsNewText(
        en = "Your class table in any calendar",
        zhHant = "把課表放進行事曆",
    ),
    body = WhatsNewText(
        en = "Choose Export ICS under More actions, right below Export screenshot, to share the term as a calendar file: each class repeats weekly until the term ends, skipping holidays.\nThe class table's top left corner now shows the week of the term, such as W12.",
        zhHant = "在課表右上角的「更多操作」選「匯出截圖」下方的「匯出 ICS」，就能把整學期的課分享成行事曆檔：每堂課每週重複到學期結束，並跳過假日。\n課表左上角也會顯示現在是學期第幾週，例如 W12。",
    ),
)

private val weekCaption = WhatsNewText(en = "Week 12 of the term", zhHant = "學期第 12 週")
private val icsCaption = WhatsNewText(en = "The whole term, as an ICS file", zhHant = "整學期的課，存成 ICS 檔")
private val menuDemoDescription = WhatsNewText(
    en = "Demo: the class table's corner shows the week, W12. More actions opens the menu, where Export ICS sits right after Export screenshot, and Export ICS opens the share sheet with the term's ICS file.",
    zhHant = "示範：課表左上角顯示第 12 週。點「更多操作」打開選單，「匯出 ICS」就在「匯出截圖」下面，點下去會打開分享選單，分享整學期課表的 ICS 檔。",
)

private const val MENU_LOOP_MILLIS = 9_000

// The steps, as parts of the loop: the week lit, the menu, Export ICS, the share sheet.
private const val MENU_OPEN = 0.34f
private const val ICS_TAPPED = 0.50f
private const val SHEET_UP = 0.58f
private const val RESET = 0.94f

@Composable
private fun ClassTableMenuDemo(animate: Boolean) {
    // Still: the share sheet up with the file, the week still in the table's corner.
    val clock = demoClock(animate, MENU_LOOP_MILLIS, still = 0.75f)
    val t = { clock.value }
    val sheet = { span(t(), ICS_TAPPED + 0.01f, SHEET_UP) * (1f - span(t(), RESET, 0.99f)) }
    Column(Modifier.demoDescription(menuDemoDescription.resolve()), horizontalAlignment = Alignment.CenterHorizontally) {
        MockScreen {
            MockOwnClassTable(week = 12, weekGlow = { window(t(), 0.04f, 0.24f, fade = 0.05f) })
            MockClassTableMenu(
                shown = { window(t(), MENU_OPEN, ICS_TAPPED + 0.01f) },
                pressed = { id -> if (id == "ics") window(t(), ICS_TAPPED - 0.03f, ICS_TAPPED + 0.01f) else 0f },
            )
            MockScrim(sheet)
            SystemShareSheet(Modifier.graphicsLayer { translationY = (1f - sheet()) * size.height })
            // ⋮, then Export ICS.
            Fingertip("more", shown = { window(t(), 0.24f, MENU_OPEN + 0.01f) }, press = { span(t(), MENU_OPEN - 0.04f, MENU_OPEN) })
            Fingertip("ics", shown = { window(t(), MENU_OPEN + 0.02f, ICS_TAPPED + 0.01f) }, press = { span(t(), ICS_TAPPED - 0.04f, ICS_TAPPED) })
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
            DemoCaption(weekCaption.resolve(), alpha = { window(t(), 0f, 0.30f) })
            DemoCaption(icsCaption.resolve(), alpha = { window(t(), 0.30f, 0.99f) })
        }
    }
}

/**
 * Android's share sheet as the export opens it: the file, named as the app names it, over a row
 * of apps to send it to, a calendar's first.
 */
@Composable
private fun SystemShareSheet(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val fileName = classTableExportFileName(stringResource(R.string.feature_class_table), "115-1", null, "ics")
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(colors.surfaceContainerLow)
                .padding(start = 10.dp, end = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(28.dp).height(4.dp).clip(CircleShape).background(colors.onSurfaceVariant.copy(alpha = 0.4f)))
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerHigh).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Event, contentDescription = null, tint = colors.onPrimaryContainer, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    MockText(fileName, size = 10.sp, weight = FontWeight.SemiBold)
                    TextLine(0.3f, height = 4.dp)
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ShareTarget(Icons.Filled.CalendarMonth)
                ShareTarget(Icons.Outlined.Mail)
                ShareTarget(Icons.Outlined.Folder)
                ShareTarget(Icons.AutoMirrored.Outlined.Send)
            }
        }
    }
}

/** An app the sheet offers: its round icon, and a line for its name. */
@Composable
private fun ShareTarget(icon: ImageVector) {
    val colors = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(colors.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
        }
        Box(Modifier.width(28.dp)) { TextLine(1f, height = 4.dp) }
    }
}
